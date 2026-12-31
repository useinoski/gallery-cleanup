package com.useinoski.gallerycleanup.review

import androidx.compose.ui.test.swipeRight
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Window
import android.view.WindowManager
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Debug unit tests, same place as the app's Compose tests. The Compose host
 * activity comes from the debug test manifest, so a release unit test cannot
 * launch it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReviewScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var bitmap: Bitmap

    @Before
    fun setUp() {
        bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
    }

    @Test
    fun sensitiveItemsAreBlurredAndPlainItemsAreNot() {
        show(
            category = MediaCategory.People,
            items = listOf(
                item(id = 1, uri = "content://sensitive", sensitive = true),
                item(id = 2, uri = "content://plain", sensitive = false),
            ),
            sdkInt = 34,
        )
        compose.onNodeWithTag("review-item-Image-1").assert(privacy(ThumbnailPrivacy.Blurred))
        compose.onNodeWithTag("review-item-Image-2").assert(privacy(ThumbnailPrivacy.Clear))
        compose.onNodeWithText("People · 2").assertIsDisplayed()
    }

    @Test
    fun sensitiveItemsOnApi30UseTheObscuredFallback() {
        show(
            category = MediaCategory.Sensitive,
            items = listOf(
                item(id = 1, uri = "content://sensitive", sensitive = true),
                item(id = 2, uri = "content://plain", sensitive = false),
            ),
            sdkInt = 30,
        )
        compose.onNodeWithTag("review-item-Image-1").assert(privacy(ThumbnailPrivacy.Obscured))
        compose.onNodeWithTag("review-item-Image-2").assert(privacy(ThumbnailPrivacy.Clear))
    }

    @Test
    fun aPlainItemWithNoThumbnailShowsTheBrokenImageIcon() {
        show(
            category = MediaCategory.People,
            items = listOf(
                item(id = 3, uri = "content://plain-missing", sensitive = false),
                item(id = 4, uri = "content://sensitive-missing", sensitive = true),
                item(id = 5, uri = "content://plain-ok", sensitive = false),
            ),
            sdkInt = 34,
            loader = ThumbnailLoader { uri, _ ->
                if (uri.endsWith("ok")) bitmap else null
            },
        )
        compose.onNodeWithTag("review-item-Image-3").assert(privacy(ThumbnailPrivacy.Clear))
        compose.onNodeWithContentDescription("Image unavailable").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Image unavailable").assertCountEquals(1)
        compose.onNodeWithTag("review-item-Image-4").assert(privacy(ThumbnailPrivacy.Hidden))
        compose.onNodeWithContentDescription("Hidden photo").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Hidden photo").assertCountEquals(1)
        compose.onNodeWithTag("review-item-Image-5").assert(privacy(ThumbnailPrivacy.Clear))
    }

    @Test
    fun aSensitiveItemWithNoThumbnailStaysAPlaceholder() {
        show(
            category = MediaCategory.Sensitive,
            items = listOf(item(id = 4, uri = "content://missing", sensitive = true)),
            sdkInt = 34,
            loader = ThumbnailLoader { _, _ -> null },
        )
        compose.onNodeWithTag("review-item-Image-4").assert(privacy(ThumbnailPrivacy.Hidden))
        compose.onNodeWithContentDescription("Hidden photo").assertIsDisplayed()
    }

    @Test
    fun revealingASensitivePhotoClearsTheBlurUntilTheScreenIsOpenedAgain() {
        val sensitive = item(id = 7, uri = "content://sensitive", sensitive = true)
        val shown = mutableStateOf(true)
        compose.setContent {
            if (shown.value) {
                MaterialTheme {
                    ReviewScreen(
                        category = MediaCategory.Sensitive.toReviewCategory(),
                        state = ReviewUiState.Items(listOf(sensitive)),
                        onBack = {},
                        thumbnails = ThumbnailLoader { _, _ -> bitmap },
                        sdkInt = 34,
                    )
                }
            }
        }
        compose.onNodeWithTag("review-item-Image-7").assert(privacy(ThumbnailPrivacy.Blurred))
        compose.onNodeWithTag("review-item-Image-7").performClick()
        compose.onNodeWithTag("review-item-Image-7").assert(privacy(ThumbnailPrivacy.Clear))
        // Leaving the composition drops the reveal set. It is not saved.
        shown.value = false
        compose.waitForIdle()
        shown.value = true
        compose.onNodeWithTag("review-item-Image-7").assert(privacy(ThumbnailPrivacy.Blurred))
    }

    @Test
    fun systemBackCallsOnBack() {
        var backed = false
        lateinit var dispatcher: OnBackPressedDispatcher
        compose.setContent {
            dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            ReviewRoute(
                category = MediaCategory.People,
                onBack = { backed = true },
            )
        }
        compose.waitForIdle()
        dispatcher.onBackPressed()
        assertTrue(backed)
    }

    @Test
    fun anEmptyCategoryShowsZeroAndBackLeaves() {
        var left = false
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.People.toReviewCategory(),
                    state = ReviewUiState.Empty,
                    onBack = { left = true },
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                )
            }
        }
        compose.onNodeWithText("People · 0").assertIsDisplayed()
        compose.onNodeWithText("Nothing waiting in this category.").assertIsDisplayed()
        compose.onAllNodesWithTag("review-item-Image-1").assertCountEquals(0)
        compose.onNodeWithText("Back").performClick()
        assertTrue(left)
    }

    @Test
    fun loadingHasNoCountYet() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Sensitive.toReviewCategory(),
                    state = ReviewUiState.Loading,
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                )
            }
        }
        compose.onNodeWithText("Nudity").assertIsDisplayed()
        compose.onNodeWithText("Loading…").assertIsDisplayed()
        compose.onAllNodesWithText("Nudity · 0").assertCountEquals(0)
    }

    @Test
    fun immodestAndSensitiveStayBlurredPlainAndSelected() {
        val cases = listOf(
            MediaCategory.Sensitive to ThumbnailPrivacy.Blurred,
            MediaCategory.Immodest to ThumbnailPrivacy.Blurred,
            MediaCategory.People to ThumbnailPrivacy.Clear,
            MediaCategory.Videos to ThumbnailPrivacy.Clear,
        ).flatMap { (category, expected) ->
            listOf(CellBlur(category, false, expected), CellBlur(category, true, expected))
        }
        val shown = mutableStateOf(cases.first())
        compose.setContent {
            val case = shown.value
            val state = listOf(scanned()).toReviewUiState(case.category.toReviewCategory())
            val cell = (state as ReviewUiState.Items).items.single()
            MaterialTheme {
                ReviewScreen(
                    category = case.category.toReviewCategory(),
                    state = state,
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    sdkInt = 34,
                    selectedKeys = if (case.selected) setOf(cell.stableKey) else emptySet(),
                )
            }
        }
        cases.forEach { case ->
            shown.value = case
            compose.waitForIdle()
            val cell = listOf(scanned()).toReviewUiState(case.category.toReviewCategory())
            val item = (cell as ReviewUiState.Items).items.single()
            assertEquals(case.category.sensitive, item.sensitive)
            compose.onNodeWithTag(item.testTag).assert(privacy(case.expected))
            if (case.selected) {
                compose.onNodeWithTag(item.checkTag, useUnmergedTree = true).assertIsDisplayed()
            } else {
                compose.onAllNodesWithTag(item.checkTag, useUnmergedTree = true).assertCountEquals(0)
            }
        }
    }

    @Test
    fun longPressSelectsWithoutRevealingAndTapTogglesTheCheck() {
        val sensitive = item(id = 7, uri = "content://sensitive", sensitive = true)
        val selected = mutableStateOf(emptySet<String>())
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Sensitive.toReviewCategory(),
                    state = ReviewUiState.Items(listOf(sensitive)),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    sdkInt = 34,
                    selectedKeys = selected.value,
                    onStartSelection = { cell -> selected.value = selected.value + cell.stableKey },
                    onToggleSelection = { cell ->
                        selected.value = if (cell.stableKey in selected.value) {
                            selected.value - cell.stableKey
                        } else {
                            selected.value + cell.stableKey
                        }
                    },
                )
            }
        }
        compose.onNodeWithTag("review-item-Image-7").performClick()
        compose.onNodeWithTag("review-item-Image-7").assert(privacy(ThumbnailPrivacy.Clear))
        compose.onNodeWithTag("review-item-Image-7").performTouchInput { longClick() }
        compose.onNodeWithTag("review-item-Image-7").assert(privacy(ThumbnailPrivacy.Blurred))
        compose.onNodeWithTag("review-item-Image-7").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Selected, true),
        )
        compose.onNodeWithTag("review-check-Image-7", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Select all").assertIsDisplayed()
        compose.onNodeWithText("Unselect all").assertIsDisplayed()
        compose.onNodeWithText("Keep").assertIsDisplayed()
        compose.onNodeWithTag("review-item-Image-7").performClick()
        compose.onAllNodesWithTag("review-check-Image-7", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("review-item-Image-7").assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected),
        )
        compose.onNodeWithTag("review-item-Image-7").assert(privacy(ThumbnailPrivacy.Clear))
        compose.onNodeWithText("Nudity · 1").assertIsDisplayed()
    }

    @Test
    fun trashButtonSitsBesideKeepAndCallsOnTrash() {
        var trashed = false
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Screenshots.toReviewCategory(),
                    state = ReviewUiState.Items(listOf(item(id = 1, uri = "content://x", sensitive = false))),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    sdkInt = 34,
                    selectedKeys = setOf("Image:1"),
                    onTrash = { trashed = true },
                )
            }
        }
        compose.onNodeWithText("Keep").assertIsDisplayed()
        compose.onNodeWithText("Trash").assertIsDisplayed().performClick()
        assertTrue(trashed)
    }

    @Test
    fun keptSnackbarOffersUndo() {
        var undone = false
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.People.toReviewCategory(),
                    state = ReviewUiState.Empty,
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    keepNotice = ReviewNotice.Kept(
                        listOf(MediaKey(MediaType.Image, 1), MediaKey(MediaType.Image, 2)),
                    ),
                    onUndoKeep = { undone = true },
                )
            }
        }
        compose.onNodeWithText("2 kept").assertIsDisplayed()
        compose.onNodeWithText("Undo").performClick()
        assertTrue(undone)
    }

    @Test
    fun reviewRouteBlocksScreenshotsUntilItLeaves() {
        val shown = mutableStateOf(true)
        lateinit var window: Window
        compose.setContent {
            window = (LocalActivity.current ?: LocalContext.current.findActivity()).window
            if (shown.value) {
                ReviewRoute(
                    category = ScanCategory.Screenshot,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        assertEquals(WindowManager.LayoutParams.FLAG_SECURE, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        shown.value = false
        compose.waitForIdle()
        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Test
    fun pixelateReplacesASingleBrightPixelWithABlock() {
        val source = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.BLACK)
        source.setPixel(0, 0, Color.WHITE)
        val obscured = pixelate(source, cells = 4)
        var light = 0
        for (y in 0 until obscured.height) {
            for (x in 0 until obscured.width) {
                if (obscured.getPixel(x, y) != Color.BLACK) light += 1
            }
        }
        assertTrue("a single white pixel should spread into a block, was $light", light > 1)
        assertTrue(obscured.width >= source.width)
        assertTrue(obscured.height >= source.height)
    }

    private fun scanned() = ScanResult(
        mediaStoreId = 1,
        contentUri = "content://media/external/images/media/1",
        mediaType = MediaType.Image,
        category = ScanCategory.Unflagged,
        confidence = 0.9f,
        modelVersion = "test",
        scannedAtEpochMillis = 1,
    )

    @Test
    fun oneAtATimeShowsOneCardAndSendsKeepAndClear() {
        val kept = mutableListOf<Long>()
        val pile = mutableStateOf(emptySet<String>())
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.People.toReviewCategory(),
                    state = ReviewUiState.Items(
                        listOf(
                            item(id = 1, uri = "content://one", sensitive = false),
                            item(id = 2, uri = "content://two", sensitive = false),
                        ),
                    ),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    sdkInt = 34,
                    selectedKeys = pile.value,
                    onStartSelection = { picked -> pile.value = pile.value + picked.stableKey },
                    initialOneAtATime = true,
                    onKeepOne = { picked -> kept += picked.id },
                )
            }
        }
        compose.onNodeWithText("1 of 2").assertIsDisplayed()
        compose.onNodeWithText("Clear").performClick()
        assertEquals(setOf("Image:1"), pile.value)
        compose.onNodeWithText("2 of 2").assertIsDisplayed()
        compose.onNodeWithText("Clear 1 now").assertIsDisplayed()
        compose.onNodeWithText("Keep").performClick()
        assertEquals(listOf(2L), kept)
        // Show all goes back to the grid, where the pile is the selection.
        compose.onNodeWithText("Show all").performClick()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
    }

    @Test
    fun aSensitiveCardStaysBlurredUntilTapped() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Sensitive.toReviewCategory(),
                    state = ReviewUiState.Items(listOf(item(id = 9, uri = "content://s", sensitive = true))),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    sdkInt = 34,
                    initialOneAtATime = true,
                )
            }
        }
        compose.onNodeWithTag(CARD_TAG).assert(privacy(ThumbnailPrivacy.Blurred))
        compose.onNodeWithTag(CARD_TAG).performClick()
        compose.onNodeWithTag(CARD_TAG).assert(privacy(ThumbnailPrivacy.Clear))
    }

    @Test
    fun backLeavesAfterTheLastCardIsCleared() {
        val state = mutableStateOf<ReviewUiState>(ReviewUiState.Items(listOf(item(1, "content://a", false))))
        var backs = 0
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.People.toReviewCategory(),
                    state = state.value,
                    onBack = { backs++ },
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    sdkInt = 34,
                    initialOneAtATime = true,
                )
            }
        }
        compose.runOnIdle { state.value = ReviewUiState.Empty }
        compose.onNodeWithText("Back").performClick()
        compose.runOnIdle { assertEquals(1, backs) }
    }

    @Test
    fun aCardWhoseKeepDidNotGoThroughComesBack() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.People.toReviewCategory(),
                    state = ReviewUiState.Items(listOf(item(1, "content://a", false))),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    sdkInt = 34,
                    initialOneAtATime = true,
                    onKeepOne = {}, // the database write failed, or a trash request is running
                )
            }
        }
        val before = compose.onNodeWithTag(CARD_TAG).fetchSemanticsNode().positionInRoot.x
        compose.onNodeWithTag(CARD_TAG).performTouchInput { swipeRight() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        val after = compose.onNodeWithTag(CARD_TAG).fetchSemanticsNode().positionInRoot.x
        assertEquals(before, after, 1f)
    }

    @Test
    fun audioFilesAreListedByNameInTheGridAndOnTheCard() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.OtherAudio.toReviewCategory(),
                    state = ReviewUiState.Items(
                        listOf(
                            item(1, "content://a", false).copy(mediaType = MediaType.Audio),
                            item(2, "content://b", false).copy(mediaType = MediaType.Audio),
                            item(3, "content://gone", false).copy(mediaType = MediaType.Audio),
                        ),
                    ),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> null },
                    audioDetails = AudioDetailsLoader { uri ->
                        when (uri) {
                            "content://a" -> AudioDetails("PTT-0001.opus", durationMillis = 65_000)
                            "content://b" -> AudioDetails("ring.ogg")
                            else -> null
                        }
                    },
                )
            }
        }
        compose.onNodeWithText("PTT-0001.opus").assertIsDisplayed()
        compose.onNodeWithText("01:05").assertIsDisplayed()
        compose.onNodeWithText("ring.ogg").assertIsDisplayed()
        compose.onNodeWithText("Audio file").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Image unavailable").assertCountEquals(0)
        compose.onNodeWithText("One at a time").performClick()
        compose.onNodeWithText("PTT-0001.opus").assertIsDisplayed()
        compose.onNodeWithText("01:05").assertIsDisplayed()
    }

    @Test
    fun audioPlaysFromTheCardAndStopsWhenTheCardIsLeft() {
        val playback = mutableStateOf(AudioPlayback())
        var stops = 0
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.OtherAudio.toReviewCategory(),
                    state = ReviewUiState.Items(
                        listOf(
                            item(1, "content://a", false).copy(mediaType = MediaType.Audio),
                            item(2, "content://b", false).copy(mediaType = MediaType.Audio),
                        ),
                    ),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> null },
                    initialOneAtATime = true,
                    playback = playback.value,
                    onTogglePlay = { uri -> playback.value = AudioPlayback(playing = uri) },
                    onStopPlay = {
                        stops++
                        playback.value = AudioPlayback()
                    },
                )
            }
        }
        compose.onNodeWithContentDescription("Play").performClick()
        compose.runOnIdle { assertEquals("content://a", playback.value.playing) }
        compose.onNodeWithContentDescription("Stop").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, stops) }
        compose.onNodeWithText("Skip").performClick()
        compose.runOnIdle { assertEquals(1, stops) }
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        compose.runOnIdle { playback.value = AudioPlayback(failed = "content://b") }
        compose.onNodeWithText("Couldn't play this file.").assertIsDisplayed()
    }

    @Test
    fun aVideoInMusicPlaysFromTheGridAndTheCard() {
        val playback = mutableStateOf(AudioPlayback())
        val video = scanned().copy(mediaType = MediaType.Video)
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Music.toReviewCategory(),
                    state = listOf(video).toReviewUiState(MediaCategory.Music.toReviewCategory()),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    playback = playback.value,
                    onTogglePlay = { uri ->
                        playback.value = AudioPlayback(playing = uri.takeIf { it != playback.value.playing })
                    },
                    onStopPlay = { playback.value = AudioPlayback() },
                )
            }
        }
        for (view in listOf("grid", "card")) {
            compose.onAllNodesWithTag(VIDEO_TAG).assertCountEquals(0)
            compose.onNodeWithContentDescription("Play").performClick()
            compose.runOnIdle { assertEquals(view, video.contentUri, playback.value.playing) }
            compose.onNodeWithTag(VIDEO_TAG).assertIsDisplayed()
            compose.runOnIdle { playback.value = playback.value.copy(videoAspect = 9f / 16f) }
            compose.onNodeWithTag(VIDEO_TAG).assertIsDisplayed()
            compose.onNodeWithContentDescription("Stop").performClick()
            compose.onAllNodesWithTag(VIDEO_TAG).assertCountEquals(0)
            compose.runOnIdle { playback.value = AudioPlayback(failed = video.contentUri) }
            compose.onNodeWithText("Couldn't play this file.").assertIsDisplayed()
            compose.runOnIdle { playback.value = AudioPlayback() }
            if (view == "grid") compose.onNodeWithText("One at a time").performClick()
        }
    }

    @Test
    fun onlyVideosInMusicGetAPlayButton() {
        for (category in reviewCategoryOrder) {
            for (type in listOf(MediaType.Image, MediaType.Video)) {
                val review = category.toReviewCategory()
                val state = listOf(scanned().copy(mediaType = type)).toReviewUiState(review) as ReviewUiState.Items
                val expected = category == MediaCategory.Music && type == MediaType.Video
                assertEquals("$category $type", expected, state.items.single().playsVideo)
            }
        }
    }

    @Test
    fun skippedItemsAreNotCalledDecided() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.People.toReviewCategory(),
                    state = ReviewUiState.Items(listOf(item(1, "content://a", false), item(2, "content://b", false))),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    initialOneAtATime = true,
                )
            }
        }
        compose.onNodeWithText("Skip").performClick()
        compose.onNodeWithText("Skip").performClick()
        compose.onNodeWithText("You skipped 2 items.").assertIsDisplayed()
        compose.onAllNodesWithText("You have decided on everything here.").assertCountEquals(0)
    }

    @Test
    fun audioRowsCanBeSelected() {
        val selected = mutableStateOf(emptySet<String>())
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Music.toReviewCategory(),
                    state = ReviewUiState.Items(listOf(item(1, "content://a", false).copy(mediaType = MediaType.Audio))),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> null },
                    selectedKeys = selected.value,
                    onStartSelection = { picked -> selected.value += picked.stableKey },
                    onToggleSelection = { picked -> selected.value -= picked.stableKey },
                )
            }
        }
        compose.onNodeWithTag("review-item-Audio-1").performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithTag("review-item-Audio-1").performClick()
        compose.onNodeWithText("Music · 1").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun trashAndKeepStayOnScreenAtTheLargestFont() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                MaterialTheme {
                    ReviewScreen(
                        category = MediaCategory.People.toReviewCategory(),
                        state = ReviewUiState.Items(listOf(item(1, "content://a", false))),
                        onBack = {},
                        thumbnails = ThumbnailLoader { _, _ -> bitmap },
                        selectedKeys = setOf("Image:1"),
                    )
                }
            }
        }
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        for (label in listOf("Select all", "Unselect all", "Trash", "Keep")) {
            val button = compose.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$label is cut off: $button", button.left >= screen.left && button.right <= screen.right)
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun inLandscapeTheCardKeepsItsHeightWithTheButtonsBesideIt() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.People.toReviewCategory(),
                    state = ReviewUiState.Items(listOf(item(1, "content://a", false))),
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    initialOneAtATime = true,
                )
            }
        }
        val card = compose.onNodeWithTag(CARD_TAG).getUnclippedBoundsInRoot()
        assertTrue("card is ${card.height} high", card.height > 200.dp)
        for (label in listOf("Clear", "Keep", "Skip")) {
            val button = compose.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$label is not beside the card", button.left >= card.right)
        }
    }

    private fun show(
        category: MediaCategory,
        items: List<ReviewItem>,
        sdkInt: Int,
        loader: ThumbnailLoader = ThumbnailLoader { _, _ -> bitmap },
    ) {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = category.toReviewCategory(),
                    state = ReviewUiState.Items(items),
                    onBack = {},
                    thumbnails = loader,
                    sdkInt = sdkInt,
                )
            }
        }
    }

    private fun item(id: Long, uri: String, sensitive: Boolean) = ReviewItem(
        id = id,
        mediaType = MediaType.Image,
        contentUri = uri,
        sensitive = sensitive,
    )

    private fun privacy(expected: ThumbnailPrivacy) = SemanticsMatcher.expectValue(ThumbnailPrivacyKey, expected)
}

private data class CellBlur(
    val category: MediaCategory,
    val selected: Boolean,
    val expected: ThumbnailPrivacy,
)

private fun Context.findActivity(): Activity {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    error("ReviewRoute is not hosted by an Activity")
}
