package com.useinoski.gallerycleanup.review

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentSender
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.useinoski.gallerycleanup.data.AnalysisOutcome
import com.useinoski.gallerycleanup.data.ReviewStatus
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Lock through [ReviewViewModel]: copy, the delete dialog, and what the
 * grid and the saved state show. Robolectric for a real [IntentSender],
 * as in [ReviewViewModelTrashTest].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReviewViewModelLockTest {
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
    fun noVaultMeansNoLockAction() {
        val vm = ReviewViewModel(
            category = MediaCategory.Sensitive.toReviewCategory(),
            pending = MutableStateFlow(lockRows(2)),
            decisions = RecordingRemoval(),
            trashRequests = TrashRequestFactory { sender() },
            started = SharingStarted.Eagerly,
        )
        assertFalse(vm.lockAvailable)
        vm.lockSelected()
        assertNull(vm.lockLaunch.value)
    }

    @Test
    fun okCommitsRemovesRowsClearsSelectionAndSaysHowMany() = runTest {
        val vault = RecordingVault()
        val decisions = RecordingRemoval()
        val saved = SavedStateHandle()
        val vm = viewModel(vault, decisions, saved)
        select(vm, 1, 3)

        vm.lockSelected()
        val launch = vm.lockLaunch.value
        assertNotNull(launch)
        assertEquals(listOf("s0", "s1"), vault.staged)
        assertEquals(arrayListOf("s0", "s1"), saved.get<ArrayList<String>>("review.lockStaged"))
        assertEquals(arrayListOf("Image:1", "Image:3"), saved.get<ArrayList<String>>("review.lockKeys"))
        assertTrue(vm.lockRunning.value)

        vm.onLockLaunched(launch!!.id)
        vm.onLockResult(true)

        assertEquals(listOf(listOf("s0", "s1")), vault.committed)
        assertEquals(listOf(listOf(MediaKey(MediaType.Image, 1), MediaKey(MediaType.Image, 3))), decisions.removed)
        assertTrue(vm.selection.value.isEmpty())
        assertEquals(ReviewNotice.Locked(2), vm.keepNotice.value)
        assertFalse(vm.lockRunning.value)
        assertNull(saved.get<ArrayList<String>>("review.lockStaged"))
    }

    @Test
    fun cancelDiscardsAndKeepsSelection() = runTest {
        val vault = RecordingVault()
        val vm = viewModel(vault, RecordingRemoval())
        select(vm, 2)

        vm.lockSelected()
        vm.onLockLaunched(vm.lockLaunch.value!!.id)
        vm.onLockResult(false)

        assertEquals(listOf(listOf("s0")), vault.discarded)
        assertTrue(vault.committed.isEmpty())
        assertEquals(setOf("Image:2"), vm.selection.value)
        assertNull(vm.keepNotice.value)
    }

    @Test
    fun aCopyFailureShowsLockFailed() = runTest {
        val vm = viewModel(RecordingVault(failAll = true), RecordingRemoval())
        select(vm, 1)
        vm.lockSelected()
        assertEquals(ReviewNotice.LockFailed, vm.keepNotice.value)
        assertNull(vm.lockLaunch.value)
        assertEquals(setOf("Image:1"), vm.selection.value)
    }

    @Test
    fun keepAndTrashWaitWhileALockRuns() = runTest {
        val decisions = RecordingRemoval()
        val vm = viewModel(RecordingVault(), decisions)
        select(vm, 1)
        vm.lockSelected()

        vm.keepSelected()
        vm.trashSelected()

        assertTrue(decisions.kept.isEmpty())
        assertNull(vm.trashLaunch.value)
    }

    @Test
    fun aRestoredBatchCommitsOnALateOk() = runTest {
        val vault = RecordingVault()
        val decisions = RecordingRemoval()
        val saved = SavedStateHandle()
        saved["review.lockStaged"] = arrayListOf("old0")
        saved["review.lockKeys"] = arrayListOf("Image:2")
        saved["review.selectedKeys"] = arrayListOf("Image:2")
        val vm = viewModel(vault, decisions, saved)
        assertTrue(vm.lockRunning.value)

        vm.onLockResult(true)

        assertEquals(listOf(listOf("old0")), vault.committed)
        assertEquals(listOf(listOf(MediaKey(MediaType.Image, 2))), decisions.removed)
        assertFalse(vm.lockRunning.value)
    }

    private fun viewModel(
        vault: LockVault,
        decisions: ReviewDecisions,
        saved: SavedStateHandle = SavedStateHandle(),
    ) = ReviewViewModel(
        category = MediaCategory.Sensitive.toReviewCategory(),
        pending = MutableStateFlow(lockRows(3)),
        decisions = decisions,
        trashRequests = TrashRequestFactory { sender() },
        savedState = saved,
        lockRequests = TrashRequestFactory { sender() },
        lockVault = vault,
        started = SharingStarted.Eagerly,
    )

    private fun select(vm: ReviewViewModel, vararg ids: Long) {
        val items = (vm.uiState.value as ReviewUiState.Items).items
        ids.forEach { id -> vm.toggleSelection(items.first { it.id == id }) }
    }

    private fun sender(): IntentSender = PendingIntent.getActivity(
        ApplicationProvider.getApplicationContext(),
        0,
        Intent(),
        PendingIntent.FLAG_IMMUTABLE,
    ).intentSender
}

private class RecordingVault(private val failAll: Boolean = false) : LockVault {
    val staged = mutableListOf<String>()
    val committed = mutableListOf<List<String>>()
    val discarded = mutableListOf<List<String>>()

    override suspend fun stage(item: TrashItem): String {
        if (failAll) throw java.io.IOException("disk full")
        val id = "s${staged.size}"
        staged += id
        return id
    }

    override suspend fun commit(ids: List<String>) {
        committed += ids
    }

    override suspend fun discard(ids: List<String>) {
        discarded += ids
    }
}

private class RecordingRemoval : ReviewDecisions {
    val kept = mutableListOf<List<MediaKey>>()
    val removed = mutableListOf<List<MediaKey>>()

    override suspend fun markKept(keys: Collection<MediaKey>) {
        kept += keys.toList()
    }

    override suspend fun markPending(keys: Collection<MediaKey>) = Unit

    override suspend fun markTrashed(keys: Collection<MediaKey>) = Unit

    override suspend fun removeLocked(keys: Collection<MediaKey>) {
        removed += keys.toList()
    }
}

private fun lockRows(count: Int): List<ScanResult> = (1L..count).map { id ->
    ScanResult(
        mediaStoreId = id,
        contentUri = "content://media/external/images/media/$id",
        mediaType = MediaType.Image,
        category = ScanCategory.Sensitive,
        confidence = 0.9f,
        modelVersion = "test",
        scannedAtEpochMillis = id,
        reviewStatus = ReviewStatus.Pending,
        analysisOutcome = AnalysisOutcome.Scored,
    )
}
