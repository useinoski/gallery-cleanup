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
 * Restore: pass the saved [restored] progress. Only [TrashProgress.current] is
 * needed to mark the right rows when a late RESULT_OK arrives. URIs for
 * [TrashProgress.remaining] are looked up with [uriFor]; a key it cannot find
 * (the file left the list) is skipped. Limitation: if the process died and no
 * result is ever delivered, nothing is marked and the user trashes again.
 *
 * Everything runs on the main thread, so there is no locking.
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
) {
    private var current: List<MediaKey> = restored?.current.orEmpty()
    private var remaining: List<MediaKey> = restored?.remaining.orEmpty()
    private val uris = mutableMapOf<MediaKey, String>()
    private var nextId = 1

    private val _launch = MutableStateFlow<TrashLaunch<R>?>(null)

    /** The next request to launch, or null. Launch it, then [acknowledge]. */
    val launch: StateFlow<TrashLaunch<R>?> = _launch.asStateFlow()

    private val _active = MutableStateFlow(false)

    /** True from [start] until the chain ends. Not set by a restore. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** Begins a chain. No items: nothing is requested. Already active: ignored. */
    fun start(items: List<TrashItem>) {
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
        advance()
    }

    /** Takes the next batch off [remaining], or reports success when none is left. */
    private fun advance() {
        while (remaining.isNotEmpty()) {
            val chunk = remaining.take(maxBatch)
            remaining = remaining.drop(chunk.size)
            val resolved = chunk.mapNotNull { key -> (uris[key] ?: uriFor(key))?.let { uri -> TrashItem(key, uri) } }
            if (resolved.isEmpty()) continue
            val request = try {
                factory.create(resolved.map { item -> item.uri })
            } catch (cancelled: CancellationException) {
                throw cancelled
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
