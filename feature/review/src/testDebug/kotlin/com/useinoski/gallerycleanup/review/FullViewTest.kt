package com.useinoski.gallerycleanup.review

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FullViewTest {
    @get:Rule
    val compose = createComposeRule()

    private val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }

    private var state by mutableStateOf<ReviewUiState>(ReviewUiState.Loading)
    private var selected by mutableStateOf(emptySet<String>())
    private var playback by mutableStateOf(AudioPlayback())
    private val kept = mutableListOf<Long>()
    private val fullLoads = mutableListOf<String>()
    private var readable = true
    private lateinit var back: OnBackPressedDispatcher

    @Test
    fun aTapOpensThePhotoAndBackReturnsToTheGrid() {
        open(MediaCategory.People, photo(1), photo(2), photo(3))
        compose.onNodeWithTag("review-item-Image-2").performClick()

        compose.onNodeWithTag("review-full-Image-2").assertIsDisplayed()
        compose.onNodeWithText("2 of 3").assertIsDisplayed()
        compose.onAllNodesWithTag("review-item-Image-2").assertCountEquals(0)
        compose.runOnIdle { assertEquals(listOf("content://Image/2"), fullLoads) }

        compose.runOnIdle { back.onBackPressed() }
        compose.onNodeWithTag("review-item-Image-2").assertIsDisplayed()
        compose.onNodeWithText("People · 3").assertIsDisplayed()

        compose.onNodeWithTag("review-item-Image-3").performClick()
        compose.onNodeWithText("3 of 3").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("People · 3").assertIsDisplayed()
    }

    @Test
    fun aSwipeShowsTheNextPhoto() {
        open(MediaCategory.People, photo(1), photo(2))
        compose.onNodeWithTag("review-item-Image-1").performClick()
        compose.onNodeWithTag("review-full-Image-1").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("review-full-Image-2").assertIsDisplayed()
        compose.onNodeWithText("2 of 2").assertIsDisplayed()
    }

    @Test
    fun aZoomedPhotoIsMovedInsteadOfTurningThePage() {
        open(MediaCategory.People, photo(1), photo(2))
        compose.onNodeWithTag("review-item-Image-1").performClick()
        compose.onNodeWithTag("review-full-Image-1").performTouchInput { doubleClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("review-full-Image-1").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("review-full-Image-1").assertIsDisplayed()
        // A second double tap shows the whole photo again, and a swipe turns the page.
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("review-full-Image-1").performTouchInput { doubleClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("review-full-Image-1").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("review-full-Image-2").assertIsDisplayed()
    }

    @Test
    fun keepAndClearBringUpTheNextPhotoAndTheLastOneCloses() {
        open(MediaCategory.People, photo(1), photo(2), photo(3))
        compose.onNodeWithTag("review-item-Image-2").performClick()

        compose.onNodeWithText("Keep").performClick()
        compose.runOnIdle { assertEquals(listOf(2L), kept) }
        compose.onNodeWithTag("review-full-Image-3").assertIsDisplayed()

        compose.onNodeWithText("Clear").performClick()
        compose.runOnIdle { assertEquals(setOf("Image:3"), selected) }
        compose.onNodeWithTag("review-full-Image-1").assertIsDisplayed()
        compose.onNodeWithText("Clear 1 now").assertIsDisplayed()

        compose.onNodeWithText("Clear").performClick()
        compose.onAllNodesWithTag("review-full-Image-1").assertCountEquals(0)
        compose.onNodeWithText("2 selected").assertIsDisplayed()
    }

    @Test
    fun aBlurredPhotoIsShownFirstOpensNextAndTheOthersStayBlurred() {
        open(MediaCategory.Sensitive, photo(1, sensitive = true), photo(2, sensitive = true))
        compose.onNodeWithTag("review-item-Image-1").performClick()
        compose.onNodeWithTag("review-item-Image-1").assert(privacy(ThumbnailPrivacy.Clear))
        compose.onNodeWithTag("review-item-Image-1").performClick()
        compose.onNodeWithTag("review-full-Image-1").assert(privacy(ThumbnailPrivacy.Clear))

        compose.onNodeWithTag("review-full-Image-1").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("review-full-Image-2").assert(privacy(ThumbnailPrivacy.Blurred))
        // The whole photo is not even read while it is hidden.
        compose.runOnIdle { assertEquals(listOf("content://Image/1"), fullLoads) }
        compose.onNodeWithTag("review-full-Image-2").performClick()
        compose.onNodeWithTag("review-full-Image-2").assert(privacy(ThumbnailPrivacy.Clear))
        compose.runOnIdle { assertEquals(listOf("content://Image/1", "content://Image/2"), fullLoads) }

        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithTag("review-item-Image-1").assert(privacy(ThumbnailPrivacy.Blurred))
        compose.onNodeWithTag("review-item-Image-2").assert(privacy(ThumbnailPrivacy.Blurred))
    }

    @Test
    fun aVideoPlaysInAnyListButNotWhileItIsBlurred() {
        open(MediaCategory.Immodest, video(1, sensitive = true), video(2, sensitive = true))
        compose.onAllNodesWithContentDescription("Play").assertCountEquals(0)
        compose.onNodeWithTag("review-item-Video-1").performClick()
        compose.onNodeWithTag("review-item-Video-1").performClick()
        compose.onNodeWithContentDescription("Play").performClick()
        compose.runOnIdle { assertEquals("content://Video/1", playback.playing) }
        compose.onNodeWithTag(VIDEO_TAG).assertIsDisplayed()

        // Hiding it again stops the sound and the picture.
        compose.onNodeWithTag("review-full-Video-1").performClick()
        compose.runOnIdle { assertNull(playback.playing) }
        compose.onAllNodesWithContentDescription("Play").assertCountEquals(0)

        compose.onNodeWithTag("review-full-Video-1").performClick()
        compose.onNodeWithContentDescription("Play").performClick()
        compose.onNodeWithTag("review-full-Video-1").performTouchInput { swipeLeft() }
        compose.runOnIdle { assertNull(playback.playing) }
    }

    @Test
    fun aBlurredVideoWithoutAPictureCanStillBeShownAndPlayed() {
        readable = false
        open(MediaCategory.Immodest, video(1, sensitive = true))
        repeat(2) { compose.onNodeWithTag("review-item-Video-1").performClick() }
        compose.onNodeWithTag("review-full-Video-1").performClick()
        compose.onNodeWithText("Tap to see").assertIsDisplayed()
        compose.onNodeWithTag("review-full-Video-1").performClick()
        compose.onNodeWithContentDescription("Play").performClick()
        compose.runOnIdle { assertEquals("content://Video/1", playback.playing) }
    }

    @Test
    fun twoFingersZoomAndDoNotTurnThePage() {
        open(MediaCategory.People, photo(1), photo(2))
        compose.onNodeWithTag("review-item-Image-1").performClick()
        val page = compose.onNodeWithTag("review-full-Image-1")
        page.performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(120f, 0f), center + Offset(20f, 0f), center + Offset(120f, 0f))
        }
        // Zoomed, so a drag moves the photo and the page stays.
        page.performTouchInput { swipeLeft() }
        compose.onNodeWithText("1 of 2").assertIsDisplayed()
        page.performTouchInput {
            pinch(center - Offset(150f, 0f), center - Offset(5f, 0f), center + Offset(150f, 0f), center + Offset(5f, 0f))
        }
        page.performTouchInput { swipeLeft() }
        compose.onNodeWithText("2 of 2").assertIsDisplayed()
    }

    @Test
    fun aBlurredVideoCardHasNoPlayButtonUntilItIsShown() {
        open(MediaCategory.Immodest, video(1, sensitive = true), oneAtATime = true)
        compose.onAllNodesWithContentDescription("Play").assertCountEquals(0)
        compose.onNodeWithTag(CARD_TAG).performClick()
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test
    fun theCardOpensTheFullViewAndClosingReturnsToTheCards() {
        open(MediaCategory.People, photo(1), photo(2), oneAtATime = true)
        compose.onNodeWithTag(CARD_TAG).performClick()
        compose.onNodeWithTag("review-full-Image-1").assertIsDisplayed()
        compose.onNodeWithText("Keep").performClick()
        compose.onNodeWithTag("review-full-Image-2").assertIsDisplayed()
        compose.runOnIdle { back.onBackPressed() }
        compose.onNodeWithTag(CARD_TAG).assertIsDisplayed()
        compose.onNodeWithText("1 of 1").assertIsDisplayed()
    }

    @Test
    fun audioRowsAreNotPages() {
        open(MediaCategory.Music, ReviewItem(7, MediaType.Audio, "content://Audio/7", sensitive = false), video(1))
        compose.onNodeWithTag("review-item-Audio-7").performClick()
        compose.onNodeWithText("Music · 2").assertIsDisplayed()
        compose.onNodeWithTag("review-item-Video-1").performClick()
        compose.onNodeWithText("1 of 1").assertIsDisplayed()
    }

    @Test
    fun rotationStaysOnThePhotoThatWasSwipedTo() {
        val restoration = StateRestorationTester(compose)
        state = ReviewUiState.Items(listOf(photo(1), photo(2), photo(3)))
        restoration.setContent { Content(MediaCategory.People, oneAtATime = false) }
        compose.onNodeWithTag("review-item-Image-1").performClick()
        compose.onNodeWithTag("review-full-Image-1").performTouchInput { swipeLeft() }
        compose.onNodeWithText("2 of 3").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("2 of 3").assertIsDisplayed()
        compose.onNodeWithTag("review-full-Image-2").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun inLandscapeTheButtonsAreBesideThePhoto() {
        open(MediaCategory.People, photo(1))
        compose.onNodeWithTag("review-item-Image-1").performClick()
        val photo = compose.onNodeWithTag("review-full-Image-1").getUnclippedBoundsInRoot()
        for (label in listOf("Clear", "Keep")) {
            val button = compose.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$label is not beside the photo", button.left >= photo.right)
        }
    }

    @Test
    fun theKeptPagePutsBackInsteadOfKeeping() {
        open(keptCategory, photo(1), photo(2, sensitive = true))
        compose.onNodeWithText("Kept · 2").assertIsDisplayed()
        compose.onAllNodesWithText("One at a time").assertCountEquals(0)
        compose.onNodeWithTag("review-item-Image-2").assert(privacy(ThumbnailPrivacy.Blurred))
        compose.onNodeWithTag("review-item-Image-1").performClick()
        compose.onAllNodesWithText("Keep").assertCountEquals(0)
        compose.onNodeWithText("Put back").performClick()
        compose.runOnIdle { assertEquals(listOf(1L), kept) }
    }

    @Test
    fun theEndSaysWhatWasDoneAndOffersTheNextList() {
        var opened = 0
        val done = Visit(removed = setOf(key(1), key(2)), kept = setOf(key(3)))
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Sensitive.toReviewCategory(),
                    state = ReviewUiState.Empty,
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    visit = done,
                    next = MediaCategory.Immodest.toReviewCategory(),
                    onOpenNext = { opened += 1 },
                )
            }
        }
        compose.onNodeWithText("This list is done.").assertIsDisplayed()
        compose.onNodeWithText("You removed 2 items.").assertIsDisplayed()
        compose.onNodeWithText("You kept 1 item.").assertIsDisplayed()
        compose.onNodeWithText("trash for up to 30 days", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Next list: Suggestive").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun undoDoesNotCoverTheNextListButton() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Sensitive.toReviewCategory(),
                    state = ReviewUiState.Empty,
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    keepNotice = ReviewNotice.Kept(listOf(key(1))),
                    visit = Visit(removed = setOf(key(2)), kept = setOf(key(1))),
                    next = MediaCategory.Immodest.toReviewCategory(),
                )
            }
        }
        val button = compose.onNodeWithText("Next list: Suggestive").performScrollTo().getUnclippedBoundsInRoot()
        val undo = compose.onNodeWithText("Undo").getUnclippedBoundsInRoot()
        assertTrue("Undo covers the button", button.bottom <= undo.top)
    }

    @Test
    fun afterTheLastListNothingIsOffered() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(
                    category = MediaCategory.Music.toReviewCategory(),
                    state = ReviewUiState.Empty,
                    onBack = {},
                    thumbnails = ThumbnailLoader { _, _ -> bitmap },
                    visit = Visit(kept = setOf(key(1))),
                )
            }
        }
        compose.onNodeWithText("That was the last list. Nothing else is waiting.").assertIsDisplayed()
        compose.onAllNodesWithText("trash", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Next list", substring = true).assertCountEquals(0)
    }

    private fun open(category: MediaCategory, vararg items: ReviewItem, oneAtATime: Boolean = false) =
        open(category.toReviewCategory(), *items, oneAtATime = oneAtATime)

    private fun open(category: ReviewCategory, vararg items: ReviewItem, oneAtATime: Boolean = false) {
        state = ReviewUiState.Items(items.toList())
        compose.setContent { Content(category, oneAtATime) }
    }

    @Composable
    private fun Content(category: MediaCategory, oneAtATime: Boolean) = Content(category.toReviewCategory(), oneAtATime)

    /** The screen with a list that behaves like the database: a kept item leaves it. */
    @Composable
    private fun Content(category: ReviewCategory, oneAtATime: Boolean) {
        back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
        MaterialTheme {
            ReviewScreen(
                category = category,
                state = state,
                onBack = {},
                thumbnails = ThumbnailLoader { _, _ -> bitmap.takeIf { readable } },
                photos = ThumbnailLoader { uri, _ ->
                    fullLoads += uri
                    bitmap
                },
                sdkInt = 34,
                selectedKeys = selected,
                onStartSelection = { item -> selected = selected + item.stableKey },
                initialOneAtATime = oneAtATime,
                onKeepOne = { item ->
                    kept += item.id
                    val left = (state as ReviewUiState.Items).items - item
                    state = if (left.isEmpty()) ReviewUiState.Empty else ReviewUiState.Items(left)
                },
                playback = playback,
                onTogglePlay = { uri -> playback = AudioPlayback(playing = uri.takeIf { it != playback.playing }) },
                onStopPlay = { playback = AudioPlayback() },
            )
        }
    }

    private fun photo(id: Long, sensitive: Boolean = false) =
        ReviewItem(id, MediaType.Image, "content://Image/$id", sensitive)

    private fun video(id: Long, sensitive: Boolean = false) =
        ReviewItem(id, MediaType.Video, "content://Video/$id", sensitive)

    private fun key(id: Long) = MediaKey(MediaType.Image, id)

    private fun privacy(expected: ThumbnailPrivacy) = SemanticsMatcher.expectValue(ThumbnailPrivacyKey, expected)
}
