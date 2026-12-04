package com.useinoski.gallerycleanup.review

import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Most URIs one `MediaStore.createTrashRequest` call gets. */
internal const val MAX_TRASH_BATCH = 2000

/**
 * Builds one system request for [uris]. `fun interface` is a Java functional
 * interface (one abstract method), so `TrashRequestFactory { uris -> ... }`
 * is like a Java lambda. The real one calls `MediaStore.createTrashRequest`
 * and returns its `IntentSender`. [R] is that type; tests use a plain String,
 * so no `android.*` class is needed here (generics like Java's `<R>`).
 */
internal fun interface TrashRequestFactory<R> {
    fun create(uris: List<String>): R
}

/**
 * Answers, for a whole batch at once, which of [uris] still exist. Same idea as
 * [TrashRequestFactory]: the real one queries the ContentResolver (see
 * [batchedUriExists]), tests pass a fake. `suspend` means the function may
 * pause and run on another thread, so a slow query never blocks the main
 * thread. The result holds the original strings. A check that cannot tell
 * (query threw) must include those URIs, so a file that may still exist is
 * never skipped.
 */
internal fun interface UriExists {
    suspend fun existing(uris: List<String>): Set<String>
}

/** One file to trash: its key (for the database) and URI (for the request). */
internal data class TrashItem(val key: MediaKey, val uri: String)

/** What [TrashCoordinator.launch] publishes. [id] makes each batch distinct. */
internal data class TrashLaunch<R>(val id: Int, val request: R)

/**
 * The keys that matter after a rotation or process death: [current] is the
 * batch whose system dialog may be open, [remaining] has not been asked yet.
 */
internal data class TrashProgress(val current: List<MediaKey>, val remaining: List<MediaKey>)

/**
 * Splits a selection into batches of at most [maxBatch] and runs them one at
 * a time. The system asks the user before anything moves to trash; this class
 * never deletes. It only calls [ReviewDecisions.markTrashed] after the system
 * returned RESULT_OK for that batch.
 *
 * Flow: [start] publishes batch 1 on [launch]. The screen launches it once and
 * calls [acknowledge]. The result comes back to [onResult]:
 * - ok: mark that batch Trashed, then publish the next batch, or after the
 *   last one call [onAllTrashed].
 * - not ok (cancel): stop. Batches already trashed stay trashed.
 * - exception while building a request or in markTrashed: call [onFailed], stop.
 *
 * Files deleted outside the app: before a request is built, items whose
 * [existing] leaves out are dropped. They are never marked and cause no error.
 * If every selected item is gone, nothing is shown and [onAllTrashed] still
 * runs so the selection clears. If the factory throws
 * `IllegalArgumentException` (a stale URI the check missed), the request is
 * rebuilt ONCE. The retry leaves out every URI that [readable] rejects (the
 * existence check cannot judge those and counts them present, so they are the
 * likely cause), then keeps the ones that still pass [existing] (one more
 * batched call). Dropped items are never marked and stay in the grid. An
 * empty retry set counts as gone (batch skipped); a second failure, or any
 * other exception, calls [onFailed].
 *
 * Restore: pass the saved [restored] progress. A non-empty
 * [TrashProgress.current] makes the chain [active] at once, so a new [start] is
 * ignored and cannot overwrite the in-flight keys. Only that current batch is
 * needed to mark the right rows when a late RESULT_OK arrives. Before the
 * remaining keys are looked up, [awaitGrid] suspends until the grid has loaded
 * (right after process death it has not, and every lookup would miss). Then
 * [uriFor] resolves [TrashProgress.remaining]; a key it cannot find (the file
 * left the list) is dropped quietly. A cancel does not wait. Limitation: if the
 * process died and no result is ever delivered, the chain stays active and
 * nothing is marked; the user must leave the screen and come back.
 *
 * The state is touched only from the main thread (the ViewModel launches
 * [start] and [onResult] on its scope); [existing] switches threads itself, so
 * there is no locking.
 */
internal class TrashCoordinator<R>(
    private val factory: TrashRequestFactory<R>,
    private val decisions: ReviewDecisions,
    private val onAllTrashed: () -> Unit,
    private val onFailed: () -> Unit,
    private val onProgress: (TrashProgress?) -> Unit = {},
    restored: TrashProgress? = null,
    private val uriFor: (MediaKey) -> String? = { null },
    private val maxBatch: Int = MAX_TRASH_BATCH,
    private val exists: UriExists = UriExists { uris -> uris.toSet() },
    private val awaitGrid: suspend () -> Unit = {},
    private val readable: (String) -> Boolean = { true },
) {
    private var current: List<MediaKey> = restored?.current.orEmpty()
    private var remaining: List<MediaKey> = restored?.remaining.orEmpty()
    private val uris = mutableMapOf<MediaKey, String>()
    private var nextId = 1

    private val _launch = MutableStateFlow<TrashLaunch<R>?>(null)

    /** The next request to launch, or null. Launch it, then [acknowledge]. */
    val launch: StateFlow<TrashLaunch<R>?> = _launch.asStateFlow()

    private val _active = MutableStateFlow(restored?.current?.isNotEmpty() == true)

    /** True from [start], or from a restore with an in-flight batch, until the chain ends. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** Begins a chain. No items: nothing is requested. Already active: ignored. */
    suspend fun start(items: List<TrashItem>) {
        if (items.isEmpty() || _active.value) return
        _active.value = true
        items.forEach { item -> uris[item.key] = item.uri }
        remaining = items.map { item -> item.key }
        current = emptyList()
        advance()
    }

    /** The screen launched [id]. Clearing it means recomposition cannot launch it again. */
    fun acknowledge(id: Int) {
        if (_launch.value?.id == id) _launch.value = null
    }

    /** The system dialog returned. [ok] is `resultCode == RESULT_OK`. */
    suspend fun onResult(ok: Boolean) {
        val batch = current
        if (batch.isEmpty()) return // stale or duplicate result
        _launch.value = null
        if (!ok) {
            finish()
            return
        }
        try {
            decisions.markTrashed(batch)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            fail()
            return
        }
        current = emptyList()
        if (remaining.isNotEmpty()) awaitGrid() // after process death the grid may still be loading
        advance()
    }

    /** Takes the next batch off [remaining], or reports success when none is left. */
    private suspend fun advance() {
        while (remaining.isNotEmpty()) {
            val chunk = remaining.take(maxBatch)
            remaining = remaining.drop(chunk.size)
            val candidates = chunk
                .mapNotNull { key -> (uris[key] ?: uriFor(key))?.let { uri -> TrashItem(key, uri) } }
            var resolved = keepExisting(candidates)
            if (resolved.isEmpty()) continue
            val request = try {
                build(resolved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalArgumentException) {
                // Stale URI: retry once without unreadable URIs, and with
                // only the ones that still exist.
                resolved = keepExisting(resolved.filter { item -> readable(item.uri) })
                if (resolved.isEmpty()) continue
                try {
                    build(resolved)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    fail()
                    return
                }
            } catch (_: Exception) {
                fail()
                return
            }
            current = resolved.map { item -> item.key }
            onProgress(TrashProgress(current, remaining))
            _launch.value = TrashLaunch(nextId++, request)
            return
        }
        finish()
        onAllTrashed()
    }

    /** One [existing] call for the whole list; empty list needs no call. */
    private suspend fun keepExisting(items: List<TrashItem>): List<TrashItem> {
        if (items.isEmpty()) return items
        val present = exists.existing(items.map { item -> item.uri })
        return items.filter { item -> item.uri in present }
    }

    private fun build(items: List<TrashItem>): R = factory.create(items.map { item -> item.uri })

    private fun fail() {
        finish()
        onFailed()
    }

    private fun finish() {
        current = emptyList()
        remaining = emptyList()
        uris.clear()
        _launch.value = null
        _active.value = false
        onProgress(null)
    }
}

/** `Image:5`, the same string as [stableKey]. */
internal fun MediaKey.toStableKey(): String = "${type.name}:$id"

/** Reverse of [toStableKey]. Null for a malformed string. */
internal fun parseStableKey(text: String): MediaKey? {
    val type = MediaType.entries.firstOrNull { it.name == text.substringBefore(':') } ?: return null
    val id = text.substringAfter(':', "").toLongOrNull() ?: return null
    return MediaKey(type = type, id = id)
}
