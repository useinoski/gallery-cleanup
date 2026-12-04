package com.useinoski.gallerycleanup.locked

import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LockedFolderViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun startsLockedAndLoadsNothingUntilUnlocked() = runTest {
        val ops = FakeOps(entries(2))
        val vm = LockedFolderViewModel(ops)
        assertEquals(LockedUiState.Locked, vm.state.value)
        assertEquals(0, ops.loads)

        vm.onUnlocked()

        assertEquals(1, ops.loads)
        assertEquals(LockedUiState.Items(entries(2)), vm.state.value)
    }

    @Test
    fun emptyFolderIsEmpty() = runTest {
        val vm = LockedFolderViewModel(FakeOps(emptyList()))
        vm.onUnlocked()
        assertEquals(LockedUiState.Empty, vm.state.value)
    }

    @Test
    fun lockForgetsEverything() = runTest {
        val vm = LockedFolderViewModel(FakeOps(entries(3)))
        vm.onUnlocked()
        vm.startSelection(entries(3)[0])
        vm.open(entries(3)[1])

        vm.lock()

        assertEquals(LockedUiState.Locked, vm.state.value)
        assertTrue(vm.selection.value.isEmpty())
        assertNull(vm.viewing.value)
        assertFalse(vm.unlocked)
    }

    @Test
    fun aLoadThatFinishesAfterLockDoesNotShowTheFolder() = runTest {
        val gate = CompletableDeferred<Unit>()
        val ops = FakeOps(entries(1), loadGate = gate)
        val vm = LockedFolderViewModel(ops)
        vm.onUnlocked()
        assertEquals(LockedUiState.Loading, vm.state.value)

        vm.lock()
        gate.complete(Unit)

        assertEquals(LockedUiState.Locked, vm.state.value)
    }

    @Test
    fun cannotOpenTheViewerWhileLocked() {
        val vm = LockedFolderViewModel(FakeOps(entries(1)))
        vm.open(entries(1)[0])
        assertNull(vm.viewing.value)
    }

    @Test
    fun moveOutRemovesWhatMovedAndKeepsFailuresSelected() = runTest {
        val all = entries(3)
        val ops = FakeOps(all, failMoveOut = setOf(all[1].id))
        val vm = LockedFolderViewModel(ops)
        vm.onUnlocked()
        vm.selectAll()

        vm.moveOutSelected()

        assertEquals(listOf(all[0].id, all[2].id), ops.movedOut)
        assertEquals(LockedNotice.MoveOutFailed(moved = 2, failed = 1), vm.notice.value)
        assertEquals(setOf(all[1].id), vm.selection.value)
        assertEquals(LockedUiState.Items(listOf(all[1])), vm.state.value)
        assertFalse(vm.busy.value)
    }

    @Test
    fun moveOutAllSucceeds() = runTest {
        val all = entries(2)
        val ops = FakeOps(all)
        val vm = LockedFolderViewModel(ops)
        vm.onUnlocked()
        vm.selectAll()
        vm.moveOutSelected()
        assertEquals(LockedNotice.MovedOut(2), vm.notice.value)
        assertEquals(LockedUiState.Empty, vm.state.value)
        assertTrue(vm.selection.value.isEmpty())
    }

    @Test
    fun deleteRemovesTheSelection() = runTest {
        val all = entries(3)
        val ops = FakeOps(all)
        val vm = LockedFolderViewModel(ops)
        vm.onUnlocked()
        vm.startSelection(all[0])
        vm.toggleSelection(all[2])

        vm.deleteSelected()

        assertEquals(listOf(setOf(all[0].id, all[2].id)), ops.deleted)
        assertEquals(LockedNotice.Deleted(2), vm.notice.value)
        assertEquals(LockedUiState.Items(listOf(all[1])), vm.state.value)
        assertTrue(vm.selection.value.isEmpty())
    }

    @Test
    fun aFailedDeleteKeepsTheSelection() = runTest {
        val all = entries(2)
        val vm = LockedFolderViewModel(FakeOps(all, deleteError = IllegalStateException("io")))
        vm.onUnlocked()
        vm.startSelection(all[0])
        vm.deleteSelected()
        assertEquals(LockedNotice.DeleteFailed, vm.notice.value)
        assertEquals(setOf(all[0].id), vm.selection.value)
    }

    @Test
    fun aFailedLoadSaysSo() = runTest {
        val vm = LockedFolderViewModel(FakeOps(entries(1), loadError = IllegalStateException("io")))
        vm.onUnlocked()
        assertEquals(LockedNotice.LoadFailed, vm.notice.value)
        assertEquals(LockedUiState.Empty, vm.state.value)
    }

    @Test
    fun backClosesTheViewerThenClearsSelectionThenLeaves() = runTest {
        val all = entries(2)
        val vm = LockedFolderViewModel(FakeOps(all))
        vm.onUnlocked()
        vm.startSelection(all[0])
        vm.open(all[1])

        assertTrue(vm.consumeBack())
        assertNull(vm.viewing.value)
        assertTrue(vm.consumeBack())
        assertTrue(vm.selection.value.isEmpty())
        assertFalse(vm.consumeBack())
    }

    private fun entries(count: Int) = (0 until count).map { i ->
        LockedEntry(
            id = "e$i",
            mediaType = MediaType.Image,
            displayName = "p$i.jpg",
            mimeType = "image/jpeg",
            relativePath = "DCIM/Camera/",
            dateTakenMillis = null,
            sizeBytes = 10,
            lockedAtMillis = (100 - i).toLong(),
            sourceUri = null,
        )
    }

    private class FakeOps(
        initial: List<LockedEntry>,
        private val failMoveOut: Set<String> = emptySet(),
        private val deleteError: Exception? = null,
        private val loadError: Exception? = null,
        private val loadGate: CompletableDeferred<Unit>? = null,
    ) : LockedFolderOps {
        private val items = initial.toMutableList()
        var loads = 0
        val movedOut = mutableListOf<String>()
        val deleted = mutableListOf<Set<String>>()

        override suspend fun load(): List<LockedEntry> {
            loads++
            loadGate?.await()
            loadError?.let { throw it }
            return items.toList()
        }

        override suspend fun delete(ids: Collection<String>) {
            deleteError?.let { throw it }
            deleted += ids.toSet()
            items.removeAll { it.id in ids }
        }

        override suspend fun moveOut(entry: LockedEntry) {
            if (entry.id in failMoveOut) throw IllegalStateException("insert refused")
            movedOut += entry.id
            items.removeAll { it.id == entry.id }
        }
    }
}
