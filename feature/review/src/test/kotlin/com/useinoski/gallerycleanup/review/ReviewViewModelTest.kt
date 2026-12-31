package com.useinoski.gallerycleanup.review

import android.content.IntentSender
import androidx.lifecycle.SavedStateHandle
import com.useinoski.gallerycleanup.data.AnalysisOutcome
import com.useinoski.gallerycleanup.data.KeptResult
import com.useinoski.gallerycleanup.data.ReviewStatus
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableSharedFlow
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.TimeUnit

/**
 * The ViewModel is given the flow [RoomScanResultStore.observePending] would
 * emit. Kept, trashed, and failed rows are dropped here even if that flow
 * contained them. A removed file never arrives as a row: the query omits it,
 * and the grid follows the next emission.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReviewViewModelTest {
    @get:Rule
    val timeout: Timeout = Timeout(15, TimeUnit.SECONDS)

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
    fun keptTrashedAndFailedRowsAreExcluded() = runTest {
        val upstream = MutableStateFlow(
            listOf(
                row(id = 1, category = ScanCategory.Sensitive),
                row(id = 2, category = ScanCategory.Sensitive, status = ReviewStatus.Kept),
                row(id = 3, category = ScanCategory.Sensitive, status = ReviewStatus.Trashed),
                row(id = 4, category = ScanCategory.Sensitive, outcome = AnalysisOutcome.Failed),
                row(id = 6, category = ScanCategory.Sensitive, type = MediaType.Video),
            ),
        )
        val items = items(viewModel(MediaCategory.Sensitive, upstream))
        assertEquals(
            listOf(1L to MediaType.Image, 6L to MediaType.Video),
            items.map { item -> item.id to item.mediaType },
        )
        assertTrue(items.all { item -> item.sensitive })
    }

    @Test
    fun immodestListShowsItsItemsBlurredAndNeverTheSensitiveUpstream() = runTest {
        // One fake flow per MediaCategory, like item_category: each list is
        // read from its own flow, so membership is not decided by the row's
        // stored scan bucket.
        val upstream = mapOf(
            MediaCategory.Sensitive to MutableStateFlow(listOf(row(id = 9, category = ScanCategory.Sensitive))),
            MediaCategory.Immodest to MutableStateFlow(listOf(row(id = 3, category = ScanCategory.Immodest))),
        )
        val immodest = viewModel(MediaCategory.Immodest, upstream.getValue(MediaCategory.Immodest))
        val sensitive = viewModel(MediaCategory.Sensitive, upstream.getValue(MediaCategory.Sensitive))

        assertEquals(listOf(3L), ids(immodest))
        assertTrue(items(immodest).all { item -> item.sensitive })
        assertEquals(listOf(9L), ids(sensitive))
        assertFalse(9L in ids(immodest))
    }

    @Test
    fun anEmptyPendingListIsTheEmptyStateNotAStuckLoadingState() = runTest {
        val upstream = MutableSharedFlow<List<ScanResult>>()
        val viewModel = viewModel(MediaCategory.People, upstream)
        assertEquals(ReviewUiState.Loading, viewModel.uiState.value)
        upstream.emit(emptyList())
        assertEquals(ReviewUiState.Empty, viewModel.uiState.value)
    }

    @Test
    fun aLaterEmissionDropsRowsTheQueryNoLongerReturns() = runTest {
        val upstream = MutableStateFlow(
            listOf(
                row(id = 2, category = ScanCategory.People, scannedAt = 30),
                row(id = 1, category = ScanCategory.People, scannedAt = 10),
            ),
        )
        val viewModel = viewModel(MediaCategory.People, upstream)
        assertEquals(listOf(2L, 1L), ids(viewModel))
        // Kept, trashed, or removed: observePending emits the list without that row.
        upstream.value = listOf(row(id = 1, category = ScanCategory.People, scannedAt = 10))
        assertEquals(listOf(1L), ids(viewModel))
        upstream.value = emptyList()
        assertEquals(ReviewUiState.Empty, viewModel.uiState.value)
    }

    @Test
    fun aPersonIsNotMarkedSensitive() = runTest {
        val upstream = MutableStateFlow(listOf(row(id = 8, category = ScanCategory.People)))
        val item = items(viewModel(MediaCategory.People, upstream)).single()
        assertFalse(item.sensitive)
        assertEquals("content://media/external/images/media/8", item.contentUri)
    }

    @Test
    fun longPressSelectsAndTapToggles() = runTest {
        val upstream = MutableStateFlow(
            listOf(
                row(id = 1, category = ScanCategory.People),
                row(id = 2, category = ScanCategory.People),
            ),
        )
        val viewModel = viewModel(MediaCategory.People, upstream)
        val first = item(viewModel, 1)
        val second = item(viewModel, 2)
        assertFalse(viewModel.consumeBack())

        viewModel.startSelection(first)
        viewModel.startSelection(first)
        assertEquals(setOf("Image:1"), viewModel.selection.value)

        viewModel.toggleSelection(second)
        assertEquals(setOf("Image:1", "Image:2"), viewModel.selection.value)
        viewModel.toggleSelection(first)
        assertEquals(setOf("Image:2"), viewModel.selection.value)
        viewModel.toggleSelection(second)
        assertTrue(viewModel.selection.value.isEmpty())
    }

    @Test
    fun selectAllTakesTheCurrentCategoryAndClearEmptiesIt() = runTest {
        val upstream = MutableStateFlow(
            listOf(
                row(id = 1, category = ScanCategory.People),
                row(id = 2, category = ScanCategory.People, type = MediaType.Video),
                row(id = 2, category = ScanCategory.People),
                row(id = 3, category = ScanCategory.People, status = ReviewStatus.Kept),
            ),
        )
        val viewModel = viewModel(MediaCategory.People, upstream)
        viewModel.selectAll()
        assertEquals(setOf("Image:1", "Video:2", "Image:2"), viewModel.selection.value)

        viewModel.clearSelection()
        assertTrue(viewModel.selection.value.isEmpty())
        assertFalse(viewModel.consumeBack())
    }

    @Test
    fun backClearsSelectionBeforeItLeaves() = runTest {
        val upstream = MutableStateFlow(listOf(row(id = 1, category = ScanCategory.People)))
        val viewModel = viewModel(MediaCategory.People, upstream)
        viewModel.startSelection(item(viewModel, 1))
        assertTrue(viewModel.consumeBack())
        assertTrue(viewModel.selection.value.isEmpty())
        assertFalse(viewModel.consumeBack())
    }

    @Test
    fun selectionSurvivesANewViewModelWithTheSameSavedState() = runTest {
        val handle = SavedStateHandle()
        val upstream = MutableStateFlow(
            listOf(
                row(id = 1, category = ScanCategory.People),
                row(id = 2, category = ScanCategory.People),
            ),
        )
        val first = viewModel(MediaCategory.People, upstream, savedState = handle)
        first.startSelection(item(first, 1))
        first.toggleSelection(item(first, 2))

        val second = viewModel(MediaCategory.People, upstream, savedState = handle)
        assertEquals(setOf("Image:1", "Image:2"), second.selection.value)
        assertEquals(setOf("Image:1", "Image:2"), visibleSelection(second.uiState.value, second.selection.value))

        second.clearSelection()
        val third = viewModel(MediaCategory.People, upstream, savedState = handle)
        assertTrue(third.selection.value.isEmpty())
    }

    @Test
    fun keepWritesKeptDropsTheRowsAndUndoRestoresThem() = runTest {
        val upstream = MutableStateFlow(
            listOf(
                row(id = 1, category = ScanCategory.People),
                row(id = 2, category = ScanCategory.People),
                row(id = 3, category = ScanCategory.People),
            ),
        )
        val decisions = RecordingDecisions(upstream)
        val viewModel = viewModel(MediaCategory.People, upstream, decisions)
        viewModel.startSelection(item(viewModel, 1))
        viewModel.toggleSelection(item(viewModel, 3))
        viewModel.keepSelected()

        assertEquals(1, decisions.kept.size)
        assertEquals(
            listOf(MediaKey(MediaType.Image, 1), MediaKey(MediaType.Image, 3)),
            decisions.kept.single(),
        )
        assertEquals(listOf(2L), ids(viewModel))
        assertTrue(viewModel.selection.value.isEmpty())
        assertEquals(2, (viewModel.keepNotice.value as ReviewNotice.Kept).count)
        assertEquals(ReviewStatus.Kept, upstream.value.first { it.mediaStoreId == 1L }.reviewStatus)
        assertEquals(ReviewStatus.Pending, upstream.value.first { it.mediaStoreId == 2L }.reviewStatus)

        viewModel.undoKeep()
        assertEquals(
            listOf(MediaKey(MediaType.Image, 1), MediaKey(MediaType.Image, 3)),
            decisions.pending.single(),
        )
        assertNull(viewModel.keepNotice.value)
        assertEquals(listOf(1L, 2L, 3L), ids(viewModel))
        assertEquals(ReviewStatus.Pending, upstream.value.first { it.mediaStoreId == 1L }.reviewStatus)
    }

    @Test
    fun keepWorksForASingleSelectedItem() = runTest {
        val upstream = MutableStateFlow(
            listOf(
                row(id = 8, category = ScanCategory.Sensitive),
                row(id = 9, category = ScanCategory.Sensitive),
            ),
        )
        val decisions = RecordingDecisions(upstream)
        val viewModel = viewModel(MediaCategory.Sensitive, upstream, decisions)
        viewModel.startSelection(item(viewModel, 9))
        viewModel.keepSelected()

        assertEquals(listOf(MediaKey(MediaType.Image, 9)), decisions.kept.single())
        assertEquals(listOf(8L), ids(viewModel))
        assertEquals(1, (viewModel.keepNotice.value as ReviewNotice.Kept).count)
        viewModel.keepSelected()
        assertEquals(1, decisions.kept.size)
    }

    @Test
    fun keepWithNothingSelectedDoesNotWrite() = runTest {
        val upstream = MutableStateFlow(listOf(row(id = 1, category = ScanCategory.People)))
        val decisions = RecordingDecisions(upstream)
        val viewModel = viewModel(MediaCategory.People, upstream, decisions)
        viewModel.keepSelected()
        assertTrue(decisions.kept.isEmpty())
        assertNull(viewModel.keepNotice.value)
        assertEquals(listOf(1L), ids(viewModel))
    }

    @Test
    fun aFailedKeepLeavesTheSelectionAndDoesNotShowKept() = runTest {
        val upstream = MutableStateFlow(
            listOf(
                row(id = 1, category = ScanCategory.People),
                row(id = 2, category = ScanCategory.People),
            ),
        )
        val decisions = ThrowingDecisions(upstream, keepError = IllegalStateException("disk full"))
        val viewModel = viewModel(MediaCategory.People, upstream, decisions)
        viewModel.startSelection(item(viewModel, 1))
        viewModel.toggleSelection(item(viewModel, 2))
        viewModel.keepSelected()

        assertEquals(setOf("Image:1", "Image:2"), viewModel.selection.value)
        assertEquals(ReviewNotice.KeepFailed, viewModel.keepNotice.value)
        assertTrue(viewModel.keepNotice.value !is ReviewNotice.Kept)
        assertEquals(listOf(1L, 2L), ids(viewModel))
        assertTrue(upstream.value.all { row -> row.reviewStatus == ReviewStatus.Pending })
    }

    @Test
    fun aFailedUndoLeavesTheRowsKept() = runTest {
        val upstream = MutableStateFlow(
            listOf(
                row(id = 4, category = ScanCategory.People),
                row(id = 5, category = ScanCategory.People),
            ),
        )
        val decisions = ThrowingDecisions(upstream, undoError = IllegalStateException("disk full"))
        val viewModel = viewModel(MediaCategory.People, upstream, decisions)
        viewModel.startSelection(item(viewModel, 4))
        viewModel.keepSelected()
        assertEquals(listOf(5L), ids(viewModel))
        assertTrue(viewModel.keepNotice.value is ReviewNotice.Kept)

        viewModel.undoKeep()

        assertEquals(ReviewNotice.UndoFailed, viewModel.keepNotice.value)
        assertEquals(listOf(5L), ids(viewModel))
        assertEquals(ReviewStatus.Kept, upstream.value.first { it.mediaStoreId == 4L }.reviewStatus)
        assertTrue(viewModel.selection.value.isEmpty())
    }

    @Test
    fun aCancelledKeepIsNotReportedAsADatabaseFailure() = runTest {
        val upstream = MutableStateFlow(listOf(row(id = 1, category = ScanCategory.People)))
        val decisions = ThrowingDecisions(upstream, keepError = kotlinx.coroutines.CancellationException("stopped"))
        val viewModel = viewModel(MediaCategory.People, upstream, decisions)
        viewModel.startSelection(item(viewModel, 1))
        viewModel.keepSelected()

        assertEquals(setOf("Image:1"), viewModel.selection.value)
        assertNull(viewModel.keepNotice.value)
        assertEquals(ReviewStatus.Pending, upstream.value.single().reviewStatus)
    }

    @Test
    fun aCancelledUndoIsNotReportedAsADatabaseFailure() = runTest {
        val upstream = MutableStateFlow(listOf(row(id = 6, category = ScanCategory.People)))
        val decisions = ThrowingDecisions(
            upstream,
            undoError = kotlinx.coroutines.CancellationException("stopped"),
        )
        val viewModel = viewModel(MediaCategory.People, upstream, decisions)
        viewModel.startSelection(item(viewModel, 6))
        viewModel.keepSelected()
        val kept = viewModel.keepNotice.value
        viewModel.undoKeep()

        assertEquals(kept, viewModel.keepNotice.value)
        assertEquals(ReviewStatus.Kept, upstream.value.single().reviewStatus)
        assertTrue(viewModel.keepNotice.value is ReviewNotice.Kept)
    }

    @Test
    fun trashRequestFailureShowsNoticeKeepsSelectionAndMarksNothing() = runTest {
        // A real IntentSender cannot be built in a JVM test, so the success
        // path is covered in TrashCoordinatorTest with a String request type.
        val upstream = MutableStateFlow(
            listOf(row(id = 1, category = ScanCategory.Screenshot), row(id = 2, category = ScanCategory.Screenshot)),
        )
        val decisions = RecordingDecisions(upstream)
        val requested = mutableListOf<List<String>>()
        val vm = viewModel(
            MediaCategory.Screenshots, upstream, decisions,
            trashRequests = TrashRequestFactory { uris ->
                requested += uris
                throw SecurityException("no access")
            },
        )
        vm.selectAll()
        vm.trashSelected()
        assertEquals(1, requested.size)
        assertEquals(ReviewNotice.TrashFailed, vm.keepNotice.value)
        assertTrue(decisions.trashed.isEmpty())
        assertEquals(setOf("Image:1", "Image:2"), vm.selection.value)
        assertNull(vm.trashLaunch.value)
        assertFalse(vm.trashRunning.value)
        // Keep still works afterwards: the guard was released.
        vm.keepSelected()
        assertEquals(1, decisions.kept.size)
    }

    @Test
    fun trashIsIgnoredWithNothingSelected() = runTest {
        val upstream = MutableStateFlow(listOf(row(id = 1, category = ScanCategory.Screenshot)))
        val vm = viewModel(MediaCategory.Screenshots, upstream)
        vm.trashSelected()
        assertNull(vm.trashLaunch.value)
        assertNull(vm.keepNotice.value)
    }

    @Test
    fun theVisitCountsEachKeptFileOnceAndUndoTakesItOut() = runTest {
        val upstream = MutableStateFlow((1L..3L).map { id -> row(id = id, category = ScanCategory.People) })
        val viewModel = viewModel(MediaCategory.People, upstream, RecordingDecisions(upstream))
        val first = item(viewModel, 1)
        viewModel.keepOne(first)
        viewModel.keepOne(first)
        viewModel.keepOne(item(viewModel, 2))
        assertEquals(2, viewModel.visit.value.kept.size)
        viewModel.undoKeep()
        assertEquals(setOf(MediaKey(MediaType.Image, 1)), viewModel.visit.value.kept)
        viewModel.endVisit()
        assertEquals(Visit(), viewModel.visit.value)
    }

    @Test
    fun onTheKeptPageKeepPutsBackAndUndoKeepsAgain() = runTest {
        val upstream = MutableStateFlow(
            (1L..3L).map { id -> row(id = id, category = ScanCategory.People, status = ReviewStatus.Kept) },
        )
        val decisions = RecordingDecisions(upstream)
        val viewModel = keptViewModel(upstream, decisions)
        assertEquals(listOf(true, false, true), items(viewModel).map { item -> item.sensitive })
        viewModel.selectAll()
        viewModel.toggleSelection(item(viewModel, 2))
        viewModel.keepSelected()

        val putBack = listOf(MediaKey(MediaType.Image, 1), MediaKey(MediaType.Image, 3))
        assertEquals(listOf(putBack), decisions.pending)
        assertTrue(decisions.kept.isEmpty())
        assertEquals(ReviewNotice.PutBack(putBack), viewModel.keepNotice.value)
        assertEquals(listOf(2L), ids(viewModel))
        assertEquals(Visit(), viewModel.visit.value)

        viewModel.undoKeep()
        assertEquals(listOf(putBack), decisions.kept)
        assertEquals(listOf(1L, 2L, 3L), ids(viewModel))
    }

    @Test
    fun aFailedPutBackSaysSoAndKeepsTheSelection() = runTest {
        val upstream = MutableStateFlow(
            listOf(row(id = 1, category = ScanCategory.People, status = ReviewStatus.Kept)),
        )
        val viewModel = keptViewModel(upstream, ThrowingDecisions(upstream, undoError = IllegalStateException("no room")))
        viewModel.startSelection(item(viewModel, 1))
        viewModel.keepSelected()
        assertEquals(ReviewNotice.PutBackFailed, viewModel.keepNotice.value)
        assertEquals(setOf("Image:1"), viewModel.selection.value)
    }

    /** Rows with an odd id come from a blurred list. */
    private fun keptViewModel(rows: Flow<List<ScanResult>>, decisions: ReviewDecisions) = ReviewViewModel(
        category = keptCategory,
        states = rows.map { all ->
            all.filter { row -> row.reviewStatus == ReviewStatus.Kept }
                .map { row -> KeptResult(row, sensitive = row.mediaStoreId % 2 == 1L) }
                .toKeptUiState()
        },
        decisions = decisions,
        trashRequests = TrashRequestFactory { error("no trash expected") },
        started = SharingStarted.Eagerly,
    )

    private fun viewModel(
        category: MediaCategory,
        pending: Flow<List<ScanResult>>,
        decisions: ReviewDecisions = NoDecisions,
        savedState: SavedStateHandle = SavedStateHandle(),
        trashRequests: TrashRequestFactory<IntentSender> = TrashRequestFactory { error("no trash expected") },
    ): ReviewViewModel = ReviewViewModel(
        category = category.toReviewCategory(),
        states = pending.map { rows -> rows.toReviewUiState(category.toReviewCategory()) },
        decisions = decisions,
        trashRequests = trashRequests,
        savedState = savedState,
        started = SharingStarted.Eagerly,
    )

    private fun item(viewModel: ReviewViewModel, id: Long): ReviewItem {
        return items(viewModel).first { item -> item.id == id }
    }

    private fun items(viewModel: ReviewViewModel): List<ReviewItem> {
        return (viewModel.uiState.value as ReviewUiState.Items).items
    }

    private fun ids(viewModel: ReviewViewModel): List<Long> = items(viewModel).map { item -> item.id }
}

class ReviewCategoryTest {
    private val hidden = setOf(MediaCategory.Screenshots, MediaCategory.ChatImages)
    private val blurred = setOf(MediaCategory.Sensitive, MediaCategory.Immodest)

    @Test
    fun immodestComesRightAfterSensitiveInTheListOrder() {
        val order = reviewCategoryOrder
        assertEquals(MediaCategory.entries - hidden, order)
        assertEquals(order.indexOf(MediaCategory.Sensitive) + 1, order.indexOf(MediaCategory.Immodest))
    }

    @Test
    fun screenshotsAndChatImagesAreNotReviewLists() {
        assertEquals(setOf(MediaCategory.Screenshots, MediaCategory.ChatImages), hidden)
        hidden.forEach { assertFalse(it.name, it in reviewCategoryOrder) }
        // The old Home route still resolves to the MediaCategory path, not the
        // scan-bucket path. That list is empty because :core:data hides it.
        assertEquals(MediaCategory.Screenshots, ScanCategory.Screenshot.toMediaCategoryOrNull())
    }

    @Test
    fun everyMediaCategoryHasATitleKeyAndTheRightBlur() {
        val titles = mapOf(
            MediaCategory.Sensitive to R.string.review_category_nudity,
            MediaCategory.Immodest to R.string.review_category_suggestive,
            MediaCategory.Screenshots to R.string.review_category_screenshots,
            MediaCategory.ChatImages to R.string.review_category_chat_images,
            MediaCategory.OldItems to R.string.review_category_old_items,
            MediaCategory.Music to R.string.review_category_music,
            MediaCategory.OtherAudio to R.string.review_category_other_audio,
            MediaCategory.Videos to R.string.review_category_videos,
            MediaCategory.People to R.string.review_category_people,
            MediaCategory.Women to R.string.review_category_women,
            MediaCategory.Men to R.string.review_category_men,
            MediaCategory.Experimental to R.string.review_category_experimental,
            MediaCategory.Anime to R.string.review_category_anime,
        )
        assertEquals(MediaCategory.entries.toSet(), titles.keys)
        MediaCategory.entries.forEach { category ->
            val review = category.toReviewCategory()
            assertEquals(category.name, titles.getValue(category), review.titleRes)
            assertEquals(category.name, category in blurred, review.sensitive)
            assertEquals(category.name, category.sensitive, review.sensitive)
        }
        assertEquals(MediaCategory.entries.size, MediaCategory.entries.map { it.toReviewCategory().key }.toSet().size)
    }

    @Test
    fun scanCategoriesMapToMediaCategories() {
        val expected = mapOf(
            ScanCategory.Sensitive to MediaCategory.Sensitive,
            ScanCategory.Immodest to MediaCategory.Immodest,
            ScanCategory.Screenshot to MediaCategory.Screenshots,
            ScanCategory.People to MediaCategory.People,
            ScanCategory.Video to MediaCategory.Videos,
            ScanCategory.AlcoholGambling to MediaCategory.Experimental,
            ScanCategory.Audio to null,
            ScanCategory.Unflagged to null,
        )
        assertEquals(ScanCategory.entries.toSet(), expected.keys)
        expected.forEach { (scan, media) -> assertEquals(scan.name, media, scan.toMediaCategoryOrNull()) }
        // Everything Home opens, except Audio, reaches the item_category path.
        val homeOpens = listOf(
            ScanCategory.Sensitive,
            ScanCategory.Immodest,
            ScanCategory.AlcoholGambling,
            ScanCategory.People,
            ScanCategory.Screenshot,
            ScanCategory.Video,
        )
        homeOpens.forEach { scan -> assertNotNull(scan.name, scan.toMediaCategoryOrNull()) }
    }

    @Test
    fun plainAndSelectedCellsUseTheSameBlurDecision() {
        listOf(MediaCategory.Sensitive, MediaCategory.Immodest).forEach { category ->
            assertEquals(category.name, ThumbnailPrivacy.Blurred, privacy(category, selected = false, sdkInt = 34))
            assertEquals(category.name, ThumbnailPrivacy.Blurred, privacy(category, selected = true, sdkInt = 34))
            assertEquals(category.name, ThumbnailPrivacy.Obscured, privacy(category, selected = false, sdkInt = 30))
            assertEquals(category.name, ThumbnailPrivacy.Obscured, privacy(category, selected = true, sdkInt = 30))
            // Tap-to-reveal clears a plain cell. Selecting it hides the photo again.
            assertEquals(
                category.name,
                ThumbnailPrivacy.Clear,
                privacy(category, selected = false, revealed = true, sdkInt = 34),
            )
            assertEquals(
                category.name,
                ThumbnailPrivacy.Blurred,
                privacy(category, selected = true, revealed = true, sdkInt = 34),
            )
        }
        listOf(MediaCategory.People, MediaCategory.Videos).forEach { category ->
            assertEquals(category.name, ThumbnailPrivacy.Clear, privacy(category, selected = false, sdkInt = 34))
            assertEquals(category.name, ThumbnailPrivacy.Clear, privacy(category, selected = true, sdkInt = 34))
        }
    }

    @Test
    fun pendingRowsInABlurredListAreMarkedBlurred() {
        MediaCategory.entries.forEach { category ->
            assertEquals(category.name, category in blurred, pendingItem(category).sensitive)
        }
    }

    private fun privacy(
        category: MediaCategory,
        selected: Boolean,
        sdkInt: Int,
        revealed: Boolean = false,
    ): ThumbnailPrivacy = thumbnailPrivacy(
        sensitive = category.toReviewCategory().sensitive,
        revealed = revealed,
        hasBitmap = true,
        sdkInt = sdkInt,
        selected = selected,
    )

    private fun pendingItem(category: MediaCategory): ReviewItem {
        val state = listOf(
            ScanResult(
                mediaStoreId = 1,
                contentUri = "content://media/external/images/media/1",
                mediaType = MediaType.Image,
                category = ScanCategory.Unflagged,
                confidence = 0.9f,
                modelVersion = "test",
                scannedAtEpochMillis = 1,
            ),
        ).toReviewUiState(category.toReviewCategory())
        return (state as ReviewUiState.Items).items.single()
    }
}

private object NoDecisions : ReviewDecisions {
    override suspend fun markKept(keys: Collection<MediaKey>) = Unit
    override suspend fun markPending(keys: Collection<MediaKey>) = Unit
    override suspend fun markTrashed(keys: Collection<MediaKey>) = Unit
}

/**
 * Same list updates as [RecordingDecisions], except [keepError] or [undoError]
 * is thrown instead of writing. A null error uses the normal status update.
 */
private class ThrowingDecisions(
    private val rows: MutableStateFlow<List<ScanResult>>,
    private val keepError: Exception? = null,
    private val undoError: Exception? = null,
) : ReviewDecisions {
    override suspend fun markKept(keys: Collection<MediaKey>) {
        keepError?.let { error -> throw error }
        setStatus(keys, ReviewStatus.Kept)
    }

    override suspend fun markPending(keys: Collection<MediaKey>) {
        undoError?.let { error -> throw error }
        setStatus(keys, ReviewStatus.Pending)
    }

    override suspend fun markTrashed(keys: Collection<MediaKey>) {
        setStatus(keys, ReviewStatus.Trashed)
    }

    private fun setStatus(keys: Collection<MediaKey>, status: ReviewStatus) {
        val selected = keys.toSet()
        rows.value = rows.value.map { row ->
            if (row.key in selected) row.copy(reviewStatus = status) else row
        }
    }
}

/**
 * Applies keep and undo to the same list the ViewModel is watching, which is
 * what [com.useinoski.gallerycleanup.data.RoomScanResultStore.observePending]
 * does after the transaction: a kept row is no longer in the pending list.
 */
private class RecordingDecisions(
    private val rows: MutableStateFlow<List<ScanResult>>,
) : ReviewDecisions {
    val kept = mutableListOf<List<MediaKey>>()
    val pending = mutableListOf<List<MediaKey>>()
    val trashed = mutableListOf<List<MediaKey>>()

    override suspend fun markTrashed(keys: Collection<MediaKey>) {
        trashed += keys.toList()
        setStatus(keys, ReviewStatus.Trashed)
    }

    override suspend fun markKept(keys: Collection<MediaKey>) {
        kept += keys.toList()
        setStatus(keys, ReviewStatus.Kept)
    }

    override suspend fun markPending(keys: Collection<MediaKey>) {
        pending += keys.toList()
        setStatus(keys, ReviewStatus.Pending)
    }

    private fun setStatus(keys: Collection<MediaKey>, status: ReviewStatus) {
        val selected = keys.toSet()
        rows.value = rows.value.map { row ->
            if (row.key in selected) row.copy(reviewStatus = status) else row
        }
    }
}

private fun row(
    id: Long,
    category: ScanCategory,
    status: ReviewStatus = ReviewStatus.Pending,
    outcome: AnalysisOutcome = AnalysisOutcome.Scored,
    type: MediaType = MediaType.Image,
    scannedAt: Long = id,
): ScanResult = ScanResult(
    mediaStoreId = id,
    contentUri = "content://media/external/images/media/$id",
    mediaType = type,
    category = category,
    confidence = 0.9f,
    modelVersion = "test",
    scannedAtEpochMillis = scannedAt,
    reviewStatus = status,
    analysisOutcome = outcome,
)
