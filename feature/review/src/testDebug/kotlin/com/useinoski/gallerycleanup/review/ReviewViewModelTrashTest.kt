package com.useinoski.gallerycleanup.review

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentSender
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
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The trash success and cancel paths of [ReviewViewModel].
 *
 * A plain JVM test cannot build an [IntentSender] (the android.jar stubs
 * throw), so [ReviewViewModelTest] never reaches a real one. Robolectric
 * supplies working Android classes: a [PendingIntent] gives a real sender,
 * and it is handed to the ViewModel through [TrashRequestFactory].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReviewViewModelTrashTest {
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
    fun okMarksTheSelectedRowsTrashedAndClearsSelection() = runTest {
        val decisions = RecordingTrash()
        val vm = viewModel(rows(3), decisions)
        select(vm, 1, 3)

        vm.trashSelected()
        val launch = assertNotNull(vm.trashLaunch.value)
        vm.onTrashLaunched(launch.id)
        vm.onTrashResult(true)

        assertEquals(listOf(listOf(key(1), key(3))), decisions.trashed)
        assertTrue(vm.selection.value.isEmpty())
        assertEquals(Visit(removed = setOf(key(1), key(3))), vm.visit.value)
    }

    @Test
    fun cancelMarksNothingAndKeepsSelection() = runTest {
        val decisions = RecordingTrash()
        val vm = viewModel(rows(3), decisions)
        select(vm, 1, 3)

        vm.trashSelected()
        val launch = assertNotNull(vm.trashLaunch.value)
        vm.onTrashLaunched(launch.id)
        vm.onTrashResult(false)

        assertTrue(decisions.trashed.isEmpty())
        assertEquals(setOf("Image:1", "Image:3"), vm.selection.value)
        assertEquals(Visit(), vm.visit.value)
    }

    @Test
    fun requestFailureShowsNoticeAndKeepsSelection() = runTest {
        val decisions = RecordingTrash()
        val vm = viewModel(rows(3), decisions, factory = { throw SecurityException("no grant") })
        select(vm, 1, 3)

        vm.trashSelected()

        assertEquals(ReviewNotice.TrashFailed, vm.keepNotice.value)
        assertTrue(decisions.trashed.isEmpty())
        assertEquals(setOf("Image:1", "Image:3"), vm.selection.value)
    }

    @Test
    fun selectionOverTheLimitRunsInTwoBatches() = runTest {
        val total = MAX_TRASH_BATCH + 1
        val decisions = RecordingTrash()
        val vm = viewModel(rows(total), decisions)
        vm.selectAll()
        assertEquals(total, vm.selection.value.size)

        vm.trashSelected()
        val first = assertNotNull(vm.trashLaunch.value)
        vm.onTrashLaunched(first.id)
        vm.onTrashResult(true)

        // Only the first batch is marked, and the selection stays until the last.
        assertEquals(listOf((1L..MAX_TRASH_BATCH).map(::key)), decisions.trashed)
        assertEquals(total, vm.selection.value.size)
        val second = assertNotNull(vm.trashLaunch.value)
        assertTrue(second.id != first.id)
        vm.onTrashLaunched(second.id)
        vm.onTrashResult(true)

        assertEquals(total, decisions.trashed.sumOf { it.size })
        assertEquals(key(total.toLong()), decisions.trashed.last().single())
        assertTrue(vm.selection.value.isEmpty())
    }

    @Test
    fun goneItemIsSkippedAndOnlyExistingOneIsTrashed() = runTest {
        val decisions = RecordingTrash()
        val vm = viewModel(rows(2), decisions, UriExists { uris -> uris.filter { !it.endsWith("/2") }.toSet() })
        vm.selectAll()

        vm.trashSelected()
        val launch = assertNotNull(vm.trashLaunch.value)
        vm.onTrashLaunched(launch.id)
        vm.onTrashResult(true)

        assertEquals(listOf(listOf(key(1))), decisions.trashed)
        assertTrue(vm.selection.value.isEmpty())
    }

    @Test
    fun allGoneClearsSelectionWithoutLaunch() = runTest {
        val decisions = RecordingTrash()
        val vm = viewModel(rows(2), decisions, UriExists { emptySet() })
        vm.selectAll()

        vm.trashSelected()

        org.junit.Assert.assertNull(vm.trashLaunch.value)
        assertTrue(decisions.trashed.isEmpty())
        assertTrue(vm.selection.value.isEmpty())
        assertEquals(null, vm.keepNotice.value)
    }

    @Test
    fun keptAndTrashedRowsAreNeverSelectedOrTrashed() = runTest {
        val decisions = RecordingTrash()
        val list = rows(3).mapIndexed { i, r ->
            when (i) {
                1 -> r.copy(reviewStatus = ReviewStatus.Kept)
                2 -> r.copy(reviewStatus = ReviewStatus.Trashed)
                else -> r
            }
        }
        val vm = viewModel(list, decisions)
        assertEquals(listOf(1L), (vm.uiState.value as ReviewUiState.Items).items.map { it.id })
        vm.selectAll()
        assertEquals(setOf("Image:1"), vm.selection.value)

        vm.trashSelected()
        val launch = assertNotNull(vm.trashLaunch.value)
        vm.onTrashLaunched(launch.id)
        vm.onTrashResult(true)

        assertEquals(listOf(listOf(key(1))), decisions.trashed)
    }

    @Test
    fun resultDuringLoadingWaitsForGridThenTrashesRemaining() = runTest {
        val decisions = RecordingTrash()
        val grid = MutableSharedFlow<List<ScanResult>>(replay = 1) // nothing emitted: Loading
        val vm = restoredViewModel(grid, decisions, current = listOf("Image:1"), remaining = listOf("Image:2"))
        assertTrue(vm.uiState.value is ReviewUiState.Loading)

        vm.onTrashResult(true)

        assertEquals(listOf(listOf(key(1))), decisions.trashed)
        assertEquals(setOf("Image:1", "Image:2"), vm.selection.value)
        org.junit.Assert.assertNull(vm.trashLaunch.value)

        grid.emit(rows(2))
        val launch = assertNotNull(vm.trashLaunch.value)
        vm.onTrashLaunched(launch.id)
        vm.onTrashResult(true)

        assertEquals(listOf(listOf(key(1)), listOf(key(2))), decisions.trashed)
        assertTrue(vm.selection.value.isEmpty())
    }

    @Test
    fun remainingMissingAfterGridLoadsIsDroppedQuietly() = runTest {
        val decisions = RecordingTrash()
        val grid = MutableSharedFlow<List<ScanResult>>(replay = 1)
        val vm = restoredViewModel(grid, decisions, current = listOf("Image:1"), remaining = listOf("Image:2"))

        vm.onTrashResult(true)
        grid.emit(rows(1))

        assertEquals(listOf(listOf(key(1))), decisions.trashed)
        org.junit.Assert.assertNull(vm.trashLaunch.value)
        assertTrue(vm.selection.value.isEmpty())
        assertEquals(null, vm.keepNotice.value)
    }

    @Test
    fun restoredChainDisablesButtonsAndIgnoresNewTrashAndKeep() = runTest {
        val decisions = RecordingTrash()
        val saved = SavedStateHandle()
        val vm = restoredViewModel(
            MutableStateFlow(rows(3)), decisions,
            current = listOf("Image:1"), remaining = listOf("Image:2"), saved = saved,
        )
        assertTrue(vm.trashRunning.value)
        vm.selectAll()

        vm.trashSelected()
        vm.keepSelected()

        org.junit.Assert.assertNull(vm.trashLaunch.value)
        assertEquals(arrayListOf("Image:1"), saved.get<ArrayList<String>>("review.trashCurrent"))
        assertEquals(arrayListOf("Image:2"), saved.get<ArrayList<String>>("review.trashRemaining"))
        assertTrue(decisions.kept.isEmpty())
    }

    private fun restoredViewModel(
        pending: Flow<List<ScanResult>>,
        decisions: ReviewDecisions,
        current: List<String>,
        remaining: List<String>,
        saved: SavedStateHandle = SavedStateHandle(),
    ): ReviewViewModel {
        saved["review.trashCurrent"] = ArrayList(current)
        saved["review.trashRemaining"] = ArrayList(remaining)
        saved["review.selectedKeys"] = ArrayList(current + remaining)
        return ReviewViewModel(
            category = MediaCategory.Sensitive.toReviewCategory(),
            states = pending.map { rows -> rows.toReviewUiState(MediaCategory.Sensitive.toReviewCategory()) },
            decisions = decisions,
            trashRequests = TrashRequestFactory { realSender() },
            savedState = saved,
            started = SharingStarted.Eagerly,
        )
    }

    private fun viewModel(
        list: List<ScanResult>,
        decisions: ReviewDecisions,
        exists: UriExists = UriExists { uris -> uris.toSet() },
        factory: TrashRequestFactory<IntentSender> = TrashRequestFactory { realSender() },
    ) = ReviewViewModel(
        category = MediaCategory.Sensitive.toReviewCategory(),
        states = MutableStateFlow(list.toReviewUiState(MediaCategory.Sensitive.toReviewCategory())),
        decisions = decisions,
        trashRequests = factory,
        uriExists = exists,
        started = SharingStarted.Eagerly,
    )

    private fun select(vm: ReviewViewModel, vararg ids: Long) {
        val items = (vm.uiState.value as ReviewUiState.Items).items
        ids.forEach { id -> vm.toggleSelection(items.first { it.id == id }) }
    }

    private fun realSender(): IntentSender = PendingIntent.getActivity(
        ApplicationProvider.getApplicationContext(),
        0,
        Intent(),
        PendingIntent.FLAG_IMMUTABLE,
    ).intentSender

    private fun key(id: Long) = MediaKey(MediaType.Image, id)

    private fun <T : Any> assertNotNull(value: T?): T {
        org.junit.Assert.assertNotNull(value)
        return value!!
    }
}

/** Records each markTrashed call. Rows stay in the list, so the grid does not change. */
private class RecordingTrash : ReviewDecisions {
    val trashed = mutableListOf<List<MediaKey>>()

    override suspend fun markTrashed(keys: Collection<MediaKey>) {
        trashed += keys.toList()
    }

    val kept = mutableListOf<List<MediaKey>>()

    override suspend fun markKept(keys: Collection<MediaKey>) {
        kept += keys.toList()
    }

    override suspend fun markPending(keys: Collection<MediaKey>) = Unit
}

private fun rows(count: Int): List<ScanResult> = (1L..count).map { id ->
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
