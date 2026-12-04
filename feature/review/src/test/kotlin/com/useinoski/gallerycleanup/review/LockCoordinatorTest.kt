package com.useinoski.gallerycleanup.review

import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The request type is a String, and [FakeVault] records what was staged,
 * committed and discarded. The rule under test: a copy is only ever
 * discarded while its original still exists.
 */
class LockCoordinatorTest {
    @Test
    fun okCommitsTheBatchDropsItsRowsAndContinues() = runTest {
        val h = Harness(maxBatch = 2)
        h.coordinator.start(items(3))
        assertEquals(listOf("s0", "s1"), h.vault.staged)
        assertEquals("r0", h.launchNext())
        assertTrue(h.vault.committed.isEmpty())

        h.coordinator.onResult(true)
        assertEquals(listOf(listOf("s0", "s1")), h.vault.committed)
        assertEquals(listOf(keys(0, 1)), h.removed)
        assertEquals("r1", h.launchNext())
        assertEquals(listOf("uri2"), h.requests[1])

        h.coordinator.onResult(true)
        assertEquals(listOf(listOf("s0", "s1"), listOf("s2")), h.vault.committed)
        assertEquals(listOf(3), h.allLocked)
        assertFalse(h.coordinator.active.value)
        assertNull(h.progress)
    }

    @Test
    fun cancelDiscardsTheCopiesAndStops() = runTest {
        val h = Harness(maxBatch = 2)
        h.coordinator.start(items(5))
        h.launchNext()
        h.coordinator.onResult(false)

        assertEquals(listOf(listOf("s0", "s1")), h.vault.discarded)
        assertTrue(h.vault.committed.isEmpty())
        assertTrue(h.removed.isEmpty())
        assertEquals(1, h.requests.size)
        assertTrue(h.allLocked.isEmpty())
        assertEquals(0, h.failed)
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun aFailedCopyDiscardsWhatWasCopiedAndDeletesNothing() = runTest {
        val h = Harness(failStageAt = 2)
        h.coordinator.start(items(4))

        assertEquals(listOf(listOf("s0", "s1")), h.vault.discarded)
        assertTrue(h.requests.isEmpty())
        assertNull(h.coordinator.launch.value)
        assertEquals(1, h.failed)
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun aFailedRequestDiscardsTheCopies() = runTest {
        val h = Harness(requestError = SecurityException("no"))
        h.coordinator.start(items(2))
        assertEquals(listOf(listOf("s0", "s1")), h.vault.discarded)
        assertEquals(1, h.failed)
    }

    @Test
    fun aFailedCommitKeepsTheCopiesStaged() = runTest {
        val h = Harness(commitError = IOException("rename"))
        h.coordinator.start(items(2))
        h.launchNext()
        h.coordinator.onResult(true)

        // The originals are gone: never discard here.
        assertTrue(h.vault.discarded.isEmpty())
        assertEquals(1, h.failed)
        assertTrue(h.removed.isEmpty())
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun aFailedRowRemovalDoesNotStopTheChain() = runTest {
        val h = Harness(removeError = IllegalStateException("db"))
        h.coordinator.start(items(1))
        h.launchNext()
        h.coordinator.onResult(true)
        assertEquals(listOf(listOf("s0")), h.vault.committed)
        assertEquals(listOf(1), h.allLocked)
        assertEquals(0, h.failed)
    }

    @Test
    fun filesAlreadyGoneAreNotCopied() = runTest {
        val h = Harness(present = setOf("uri1"))
        h.coordinator.start(items(3))
        assertEquals(listOf("s0"), h.vault.staged)
        assertEquals(listOf("uri1"), h.requests.single())
        h.launchNext()
        h.coordinator.onResult(true)
        assertEquals(listOf(listOf(MediaKey(MediaType.Image, 1))), h.removed)
    }

    @Test
    fun everythingGoneEndsWithoutADialog() = runTest {
        val h = Harness(present = emptySet())
        h.coordinator.start(items(2))
        assertTrue(h.requests.isEmpty())
        assertTrue(h.vault.staged.isEmpty())
        assertEquals(listOf(0), h.allLocked)
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun progressIsSavedForTheOpenDialogAndCleared() = runTest {
        val h = Harness()
        h.coordinator.start(items(2))
        assertEquals(LockProgress(listOf("s0", "s1"), keys(0, 1)), h.progress)
        h.launchNext()
        h.coordinator.onResult(true)
        assertNull(h.progress)
    }

    @Test
    fun aRestoredBatchIsActiveAndCommitsOnALateOk() = runTest {
        val restored = LockProgress(listOf("old0", "old1"), keys(7, 8))
        val h = Harness(restored = restored)
        assertTrue(h.coordinator.active.value)

        // A new Lock cannot overwrite the in-flight batch.
        h.coordinator.start(items(1))
        assertTrue(h.vault.staged.isEmpty())

        h.coordinator.onResult(true)
        assertEquals(listOf(listOf("old0", "old1")), h.vault.committed)
        assertEquals(listOf(keys(7, 8)), h.removed)
        assertEquals(listOf(2), h.allLocked)
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun aRestoredBatchIsDiscardedOnALateCancel() = runTest {
        val h = Harness(restored = LockProgress(listOf("old0"), keys(7)))
        h.coordinator.onResult(false)
        assertEquals(listOf(listOf("old0")), h.vault.discarded)
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun aDuplicateResultIsIgnored() = runTest {
        val h = Harness()
        h.coordinator.start(items(1))
        h.launchNext()
        h.coordinator.onResult(true)
        h.coordinator.onResult(false)
        assertTrue(h.vault.discarded.isEmpty())
        assertEquals(1, h.vault.committed.size)
    }

    @Test
    fun copyingReportsProgressAndClearsBeforeTheDialog() = runTest {
        val seen = mutableListOf<LockCopying?>()
        lateinit var h: Harness
        h = Harness(onStage = { seen += h.coordinator.copying.value })
        h.coordinator.start(items(2))
        assertEquals(listOf(LockCopying(0, 2), LockCopying(1, 2)), seen)
        assertNull(h.coordinator.copying.value)
    }

    private fun items(count: Int) = (0 until count).map { i ->
        TrashItem(MediaKey(MediaType.Image, i.toLong()), "uri$i")
    }

    private fun keys(vararg ids: Long) = ids.map { MediaKey(MediaType.Image, it) }

    private class FakeVault(
        private val failStageAt: Int?,
        private val commitError: Exception?,
        private val onStage: () -> Unit,
    ) : LockVault {
        val staged = mutableListOf<String>()
        val committed = mutableListOf<List<String>>()
        val discarded = mutableListOf<List<String>>()
        private var next = 0

        override suspend fun stage(item: TrashItem): String {
            onStage()
            if (failStageAt == next) throw IOException("copy failed")
            val id = "s${next++}"
            staged += id
            return id
        }

        override suspend fun commit(ids: List<String>) {
            commitError?.let { throw it }
            committed += ids
        }

        override suspend fun discard(ids: List<String>) {
            discarded += ids
        }
    }

    private class Harness(
        maxBatch: Int = MAX_LOCK_BATCH,
        failStageAt: Int? = null,
        commitError: Exception? = null,
        requestError: Exception? = null,
        removeError: Exception? = null,
        present: Set<String>? = null,
        restored: LockProgress? = null,
        onStage: () -> Unit = {},
    ) {
        val vault = FakeVault(failStageAt, commitError, onStage)
        val requests = mutableListOf<List<String>>()
        val removed = mutableListOf<List<MediaKey>>()
        val allLocked = mutableListOf<Int>()
        var failed = 0
        var progress: LockProgress? = null

        val coordinator = LockCoordinator(
            factory = TrashRequestFactory { uris ->
                requestError?.let { throw it }
                requests += uris
                "r${requests.size - 1}"
            },
            vault = vault,
            onLocked = { keys ->
                removeError?.let { throw it }
                removed += keys
            },
            onAllLocked = { count -> allLocked += count },
            onFailed = { failed++ },
            onProgress = { progress = it },
            restored = restored,
            maxBatch = maxBatch,
            exists = UriExists { uris -> if (present == null) uris.toSet() else uris.filter { it in present }.toSet() },
        )

        /** Plays the screen: take the published request and acknowledge it. */
        fun launchNext(): String {
            val launch = coordinator.launch.value ?: error("nothing to launch")
            coordinator.acknowledge(launch.id)
            return launch.request
        }
    }
}
