package com.useinoski.gallerycleanup.review

import com.useinoski.gallerycleanup.model.MediaKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Most files copied before one system delete dialog. Smaller than
 * [MAX_TRASH_BATCH] because every file is copied first: a batch of videos
 * can be gigabytes, and a cancel throws that copy away.
 */
internal const val MAX_LOCK_BATCH = 100

/**
 * The locked folder as the review screen sees it. The real one is
 * `LockedFolderImporter` in `:feature:locked`; tests pass a fake.
 */
internal interface LockVault {
    /** Copies [item] into staging. Returns the staged id. Throws on failure; nothing is left then. */
    suspend fun stage(item: TrashItem): String

    /** The originals are gone: keep the copies. */
    suspend fun commit(ids: List<String>)

    /** The originals are still there: drop the copies. */
    suspend fun discard(ids: List<String>)
}

/** Files copied so far in the current run, for the progress line. */
internal data class LockCopying(val done: Int, val total: Int)

/**
 * The batch whose system delete dialog may be open: staged ids and their
 * review keys, index for index. Saved so a result that arrives after process
 * death still commits or discards the right copies.
 */
internal data class LockProgress(val stagedIds: List<String>, val keys: List<MediaKey>)

/**
 * Moves a selection into the locked folder, one batch of at most [maxBatch]
 * at a time:
 * 1. Copy every file of the batch into the locked folder's staging area.
 * 2. Ask the system to delete the originals (`MediaStore.createDeleteRequest`,
 *    built by [factory]). The user confirms in the system's own dialog.
 * 3. RESULT_OK: commit the copies, then [onLocked] drops the review rows,
 *    then the next batch. Anything else: discard the copies and stop; the
 *    originals are untouched and the selection stays.
 *
 * Deleting is not trashing on purpose: a file in the system trash is still
 * visible in Files and in some galleries' trash views for 30 days, which
 * would defeat the point of locking it.
 *
 * Failure handling, always on the side of keeping a copy:
 * - A copy fails (unreadable file, disk full): the batch's copies are
 *   discarded, nothing is deleted, [onFailed].
 * - Building the request throws: same.
 * - [LockVault.commit] throws after RESULT_OK: the originals are already
 *   gone, so the copies are NOT discarded. They stay staged; the locked
 *   folder screen commits them the next time it opens (it sees that the
 *   originals are gone). [onFailed] runs and the chain stops.
 * - The process dies while copying: the staged copies' originals still
 *   exist, so the locked folder screen discards them later.
 * - The process dies with the dialog open: [restored] brings back the batch
 *   so a late result still commits or discards it. Batches after it are not
 *   restored; their items stay selected for another Lock.
 *
 * Files deleted outside the app are dropped before copying, through the same
 * [UriExists] check the trash uses. Like [TrashCoordinator], state is only
 * touched from the main thread.
 */
internal class LockCoordinator<R>(
    private val factory: TrashRequestFactory<R>,
    private val vault: LockVault,
    private val onLocked: suspend (List<MediaKey>) -> Unit,
    private val onAllLocked: (count: Int) -> Unit,
    private val onFailed: () -> Unit,
    private val onProgress: (LockProgress?) -> Unit = {},
    restored: LockProgress? = null,
    private val maxBatch: Int = MAX_LOCK_BATCH,
    private val exists: UriExists = UriExists { uris -> uris.toSet() },
) {
    private var current: LockProgress? = restored?.takeIf { it.stagedIds.isNotEmpty() }
    private var remaining: List<TrashItem> = emptyList()
    private var total = 0
    private var copied = 0
    private var locked = 0
    private var nextId = 1

    private val _launch = MutableStateFlow<TrashLaunch<R>?>(null)

    /** The next delete dialog to launch, or null. Launch it, then [acknowledge]. */
    val launch: StateFlow<TrashLaunch<R>?> = _launch.asStateFlow()

    private val _active = MutableStateFlow(current != null)

    /** True from [start] (or a restore with a batch in flight) until the chain ends. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _copying = MutableStateFlow<LockCopying?>(null)

    /** Non-null while files are being copied. */
    val copying: StateFlow<LockCopying?> = _copying.asStateFlow()

    /** Begins a chain. No items, or already active: ignored. */
    suspend fun start(items: List<TrashItem>) {
        if (items.isEmpty() || _active.value) return
        _active.value = true
        remaining = items
        total = items.size
        copied = 0
        locked = 0
        advance()
    }

    /** The screen launched [id]. */
    fun acknowledge(id: Int) {
        if (_launch.value?.id == id) _launch.value = null
    }

    /** The system delete dialog returned. [ok] is `resultCode == RESULT_OK`. */
    suspend fun onResult(ok: Boolean) {
        val batch = current ?: return // stale or duplicate result
        current = null
        _launch.value = null
        if (!ok) {
            discardQuietly(batch.stagedIds)
            finish()
            return
        }
        try {
            vault.commit(batch.stagedIds)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Originals are gone; the copies stay staged for recovery.
            fail()
            return
        }
        locked += batch.keys.size
        try {
            onLocked(batch.keys)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Only the review rows. The next scan marks those files removed.
        }
        advance()
    }

    private suspend fun advance() {
        while (remaining.isNotEmpty()) {
            val chunk = remaining.take(maxBatch)
            remaining = remaining.drop(chunk.size)
            val present = if (chunk.isEmpty()) chunk else {
                val found = exists.existing(chunk.map { it.uri })
                chunk.filter { it.uri in found }
            }
            copied += chunk.size - present.size
            if (present.isEmpty()) continue
            val staged = ArrayList<String>(present.size)
            val request = try {
                for (item in present) {
                    _copying.value = LockCopying(copied, total)
                    staged += vault.stage(item)
                    copied++
                }
                _copying.value = null
                factory.create(present.map { it.uri })
            } catch (cancelled: CancellationException) {
                // The screen went away mid-copy. The originals were never
                // touched, so the copies go.
                withContext(NonCancellable) { discardQuietly(staged) }
                _copying.value = null
                throw cancelled
            } catch (_: Exception) {
                discardQuietly(staged)
                fail()
                return
            }
            val progress = LockProgress(staged.toList(), present.map { it.key })
            current = progress
            onProgress(progress)
            _launch.value = TrashLaunch(nextId++, request)
            return
        }
        val count = locked
        finish()
        onAllLocked(count)
    }

    private suspend fun discardQuietly(ids: List<String>) {
        if (ids.isEmpty()) return
        try {
            vault.discard(ids)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The originals still exist; the locked folder screen discards
            // these on its next open.
        }
    }

    private fun fail() {
        finish()
        onFailed()
    }

    private fun finish() {
        current = null
        remaining = emptyList()
        _copying.value = null
        _launch.value = null
        _active.value = false
        onProgress(null)
    }
}
