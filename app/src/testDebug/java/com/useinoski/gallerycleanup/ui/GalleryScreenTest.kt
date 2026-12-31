package com.useinoski.gallerycleanup.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.useinoski.gallerycleanup.media.MediaCounts
import com.useinoski.gallerycleanup.model.LibraryAccess
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.model.PermissionState
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.model.ScanProgress
import com.useinoski.gallerycleanup.model.ScanRun
import com.useinoski.gallerycleanup.model.TypeProgress
import com.useinoski.gallerycleanup.ui.home.HomeScreen
import com.useinoski.gallerycleanup.ui.home.HomeTileCounts
import com.useinoski.gallerycleanup.ui.home.homeTiles
import com.useinoski.gallerycleanup.ui.onboarding.OnboardingScreen
import com.useinoski.gallerycleanup.ui.permission.PermissionGate
import com.useinoski.gallerycleanup.ui.settings.NoticesRoute
import com.useinoski.gallerycleanup.ui.settings.ReviewSettingsScreen
import com.useinoski.gallerycleanup.settings.NudityStrictness
import com.useinoski.gallerycleanup.ui.theme.GalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GalleryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun onboardingShowsThePrivacyPromiseAndDoesNotAskForAccess() {
        var continued = false
        compose.setContent {
            GalleryTheme {
                OnboardingScreen(onContinue = { continued = true })
            }
        }
        compose.onNodeWithText("Your photos never leave your phone. No account, no uploads.").assertIsDisplayed()
        compose.onAllNodesWithText("Allow photos and videos").assertCountEquals(0)
        compose.onNodeWithText("Continue").performClick()
        assertTrue(continued)
    }

    @Test
    fun partialAccessOffersSelectMoreAndAllowAll() {
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Partial,
                        videos = PermissionState.Partial,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 2, videos = 0, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress.from(ScanRun.IDLE),
                    onStartScan = {},
                    onCancelScan = {},
                )
            }
        }
        compose.onNodeWithText("2").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Only the photos and videos you selected are visible. These counts leave out the rest of the library.")
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText("Select more").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Allow all").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Turn on audio scanning").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun permanentlyDeniedPermissionOffersSettings() {
        compose.setContent {
            GalleryTheme {
                PermissionGate(
                    access = LibraryAccess(
                        images = PermissionState.PermanentlyDenied,
                        videos = PermissionState.PermanentlyDenied,
                        audio = PermissionState.Denied,
                    ),
                    onAllowPhotos = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.onNodeWithText("Open Settings").assertIsDisplayed()
        compose.onAllNodesWithText("Allow photos and videos").assertCountEquals(0)
        compose.onNodeWithText("Photo and video access is blocked. Tahir cannot count anything until you allow it in Settings. Nothing is uploaded either way.")
            .assertIsDisplayed()
    }

    @Test
    fun enabledAudioShowsMusicAndOtherCounts() {
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Full,
                        audio = PermissionState.Full,
                    ),
                    counts = MediaCounts(images = 4, videos = 1, music = 30, otherAudio = 6),
                    audioScanningEnabled = true,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress.from(ScanRun.IDLE),
                    onStartScan = {},
                    onCancelScan = {},
                )
            }
        }
        compose.onNodeWithText("36 files").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Turn on audio scanning").assertCountEquals(0)
    }

    @Test
    fun runningScanShowsProgressPerTypeAndCancel() {
        var cancelled = false
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Full,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 40, videos = 2, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(
                        phase = ScanPhase.Running,
                        byType = listOf(
                            TypeProgress(MediaType.Image, scanned = 4, total = 10),
                            TypeProgress(MediaType.Video, scanned = 0, total = 2),
                        ),
                        detail = null,
                    ),
                    onStartScan = {},
                    onCancelScan = { cancelled = true },
                )
            }
        }
        compose.onNodeWithText("4 of 12").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Photos · 4 of 10").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Videos · 0 of 2").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel scan").performScrollTo().performClick()
        assertTrue(cancelled)
    }

    @Test
    fun aDoubleTapOnStartDoesNotCancelTheScan() {
        var time = 10_000L
        var workActive by mutableStateOf(false)
        var cancels = 0
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Full,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 10, videos = 0, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress.from(ScanRun.IDLE),
                    workActive = workActive,
                    onStartScan = { workActive = true },
                    onCancelScan = {
                        cancels++
                        workActive = false
                    },
                    now = { time },
                )
            }
        }
        compose.onNodeWithText("Start scan").performScrollTo().performClick()
        repeat(4) {
            time += 300
            compose.onNodeWithText("Cancel scan").performScrollTo().performClick()
        }
        compose.runOnIdle { assertEquals(0, cancels) }
        // A tap the user meant, once the burst is over.
        time += 1_000
        compose.onNodeWithText("Cancel scan").performClick()
        compose.runOnIdle { assertEquals(1, cancels) }
    }

    @Test
    fun activeWorkShowsCancelEvenWhenTheStoredPhaseIsCancelled() {
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Denied,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 10, videos = null, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(
                        phase = ScanPhase.Cancelled,
                        byType = listOf(TypeProgress(MediaType.Image, scanned = 4, total = 10)),
                        detail = null,
                    ),
                    workActive = true,
                    onStartScan = {},
                    onCancelScan = {},
                )
            }
        }
        compose.onNodeWithText("Scanning the library on this phone. Nothing is uploaded.")
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText("4 of 10").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel scan").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Start scan").assertCountEquals(0)
    }

    @Test
    fun aCancelledRunWithNoWorkOffersOneStart() {
        var started = 0
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Denied,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 10, videos = null, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(
                        phase = ScanPhase.Cancelled,
                        byType = listOf(TypeProgress(MediaType.Image, scanned = 4, total = 10)),
                        detail = null,
                    ),
                    workActive = false,
                    onStartScan = { started += 1 },
                    onCancelScan = {},
                )
            }
        }
        compose.onNodeWithText("Scan cancelled. Start again to continue from the last saved batch.")
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText("Start scan").performScrollTo().performClick()
        assertTrue(started == 1)
        compose.onAllNodesWithText("Cancel scan").assertCountEquals(0)
    }

    @Test
    fun idleScanStartsAndAFinishedScanOffersAnotherPass() {
        var started = 0
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Denied,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 1, videos = null, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress.from(ScanRun.IDLE),
                    onStartScan = { started += 1 },
                    onCancelScan = {},
                )
            }
        }
        compose.onNodeWithText("Start scan").performScrollTo().performClick()
        assertTrue(started == 1)
        compose.onAllNodesWithText("Cancel scan").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Nudity: 0").assertCountEquals(0)
    }

    @Test
    fun aFinishedScanShowsOneCountPerFlaggedCategory() {
        val flagged = HomeTileCounts(
            pending = homeTiles.associateWith { category ->
                when (category) {
                    MediaCategory.Sensitive -> 2
                    MediaCategory.People -> 5
                    MediaCategory.Videos -> 1
                    MediaCategory.Music -> 7
                    MediaCategory.OtherAudio -> 4
                    else -> 0
                }
            },
        )
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Full,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 20, videos = 4, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(phase = ScanPhase.Completed, byType = emptyList(), detail = null),
                    onStartScan = {},
                    onCancelScan = {},
                    flaggedCounts = flagged,
                )
            }
        }
        compose.onNodeWithContentDescription("Nudity: 2").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("People: 5").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Videos: 1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Suggestive: 0").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Experimental: 0").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Music: 7").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Voice notes and other audio: 4").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Music: 7").assertHasClickAction()
        compose.onNodeWithContentDescription("Voice notes and other audio: 4").assertHasClickAction()
        compose.onAllNodesWithText("Screenshots", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Unflagged").assertCountEquals(0)
        compose.onNodeWithContentDescription("Nudity: 2").assertHasClickAction()
        compose.onNodeWithContentDescription("People: 5").assertHasClickAction()
        compose.onNodeWithContentDescription("Videos: 1").assertHasClickAction()
        compose.onNodeWithContentDescription("Suggestive: 0").assertHasNoClickAction()
    }

    @Test
    fun aReviewButtonOpensThatCategory() {
        val opened = mutableListOf<MediaCategory>()
        val flagged = HomeTileCounts(
            pending = homeTiles.associateWith { category ->
                if (category == MediaCategory.Sensitive || category == MediaCategory.OtherAudio) 2 else 0
            },
        )
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Full,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 20, videos = 4, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(phase = ScanPhase.Completed, byType = emptyList(), detail = null),
                    onStartScan = {},
                    onCancelScan = {},
                    flaggedCounts = flagged,
                    onOpenReview = { category -> opened += category },
                )
            }
        }
        compose.onNodeWithContentDescription("Nudity: 2").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Voice notes and other audio: 2").performScrollTo().performClick()
        assertEquals(listOf(MediaCategory.Sensitive, MediaCategory.OtherAudio), opened)
        compose.onNodeWithContentDescription("Music: 0").assertHasNoClickAction()
        compose.onNodeWithContentDescription("Suggestive: 0").assertHasNoClickAction()
    }

    @Test
    fun otherAudioIsListedButNotCountedOrOpenedByStartClearing() {
        val cleared = mutableListOf<MediaCategory>()
        showCounts(
            mapOf(MediaCategory.People to 5, MediaCategory.Music to 3, MediaCategory.OtherAudio to 1438),
            onStartClearing = { cleared += it },
        )

        compose.onNodeWithText("8").assertIsDisplayed()
        compose.onNodeWithText("items left to clear").assertIsDisplayed()
        compose.onNodeWithContentDescription("Voice notes and other audio: 1,438").performScrollTo().assertHasClickAction()
        compose.onNodeWithText("Start clearing").performScrollTo().performClick()
        assertEquals(listOf(MediaCategory.People), cleared)
    }

    @Test
    fun onlyOtherAudioLeftIsAllClearAndTheListStillOpens() {
        val opened = mutableListOf<MediaCategory>()
        showCounts(mapOf(MediaCategory.OtherAudio to 1438), onOpenReview = { opened += it })

        compose.onNodeWithText("All clear. Nothing is waiting.").assertIsDisplayed()
        compose.onAllNodesWithText("Start clearing").assertCountEquals(0)
        compose.onNodeWithContentDescription("Voice notes and other audio: 1,438").performScrollTo().performClick()
        assertEquals(listOf(MediaCategory.OtherAudio), opened)
    }

    @Test
    fun otherAudioStaysListedBeforeAScanHasRun() {
        showCounts(mapOf(MediaCategory.OtherAudio to 4), phase = ScanPhase.Idle)

        compose.onNodeWithContentDescription("Voice notes and other audio: 4").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun keptItemsHaveTheirOwnRowOnlyWhenThereAreSome() {
        var opened = 0
        val kept = mutableStateOf(0)
        showCounts(emptyMap(), keptCount = { kept.value }, onOpenKept = { opened += 1 })
        compose.onAllNodesWithText("Items you kept").assertCountEquals(0)
        compose.runOnIdle { kept.value = 1200 }
        compose.onNodeWithContentDescription("Items you kept: 1,200").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    /** Home with full photo and video access and [pending] items in the lists. */
    private fun showCounts(
        pending: Map<MediaCategory, Int>,
        phase: ScanPhase = ScanPhase.Completed,
        onOpenReview: (MediaCategory) -> Unit = {},
        onStartClearing: (MediaCategory) -> Unit = {},
        keptCount: () -> Int = { 0 },
        onOpenKept: () -> Unit = {},
    ) {
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Full,
                        audio = PermissionState.Full,
                    ),
                    counts = MediaCounts(images = 20, videos = 4, music = 3, otherAudio = 1438),
                    audioScanningEnabled = true,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(phase = phase, byType = emptyList(), detail = null),
                    onStartScan = {},
                    onCancelScan = {},
                    flaggedCounts = HomeTileCounts(pending = homeTiles.associateWith { tile -> pending[tile] ?: 0 }),
                    onOpenReview = onOpenReview,
                    onStartClearing = onStartClearing,
                    keptCount = keptCount(),
                    onOpenKept = onOpenKept,
                )
            }
        }
    }

    @Test
    fun accessRevokedTellsTheUserToGrantAccessAgain() {
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Denied,
                        videos = PermissionState.Denied,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = null, videos = null, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(
                        phase = ScanPhase.AccessRevoked,
                        byType = emptyList(),
                        detail = "Media access was removed — grant access to continue scanning.",
                    ),
                    onStartScan = {},
                    onCancelScan = {},
                )
            }
        }
        compose.onNodeWithText("Media access was removed — grant access to continue scanning.")
            .assertIsDisplayed()
    }

    @Test
    fun accessGivenBackSaysTheScanCanContinue() {
        var videos: PermissionState by mutableStateOf(PermissionState.Full)
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = videos,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = null, videos = null, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(
                        phase = ScanPhase.AccessRevoked,
                        byType = listOf(
                            TypeProgress(MediaType.Image, scanned = 4, total = 10),
                            TypeProgress(MediaType.Video, scanned = 0, total = 2),
                        ),
                        detail = "Media access was removed — grant access to continue scanning.",
                    ),
                    onStartScan = {},
                    onCancelScan = {},
                )
            }
        }
        compose.onNodeWithText("Access is back. Start the scan to continue from the last saved batch.")
            .assertIsDisplayed()
        // The scan was reading videos too, so photos alone are not enough.
        videos = PermissionState.Denied
        compose.onNodeWithText("Media access was removed — grant access to continue scanning.")
            .assertIsDisplayed()
    }

    @Test
    fun selectedPhotosDoesNotShowTheRevokedMessage() {
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Partial,
                        videos = PermissionState.Partial,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 3, videos = 1, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(phase = ScanPhase.Completed, byType = emptyList(), detail = null),
                    onStartScan = {},
                    onCancelScan = {},
                )
            }
        }
        compose.onNodeWithText("Scan finished. Nothing was deleted.").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Media access was removed — grant access to continue scanning.")
            .assertCountEquals(0)
        compose.onNodeWithText("Only the photos and videos you selected are visible. These counts leave out the rest of the library.")
            .performScrollTo()
            .assertIsDisplayed()
    }
    @Test
    fun aHiddenListLeavesHomeAndSettingsOpensFromTheHeader() {
        var settingsOpened = 0
        val flagged = HomeTileCounts(pending = homeTiles.associateWith { 3 })
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Full,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 20, videos = 4, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(phase = ScanPhase.Completed, byType = emptyList(), detail = null),
                    onStartScan = {},
                    onCancelScan = {},
                    flaggedCounts = flagged,
                    hiddenCategories = setOf(MediaCategory.People, MediaCategory.Music),
                    onOpenReviewSettings = { settingsOpened += 1 },
                )
            }
        }
        compose.onNodeWithContentDescription("Nudity: 3").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithContentDescription("People: 3").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("People: 0").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Music: 3").assertCountEquals(0)
        compose.onNodeWithContentDescription("Voice notes and other audio: 3").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Settings").performScrollTo().performClick()
        assertEquals(1, settingsOpened)
    }

    @Test
    fun everyListHiddenSaysSoInsteadOfAnEmptyBlock() {
        compose.setContent {
            GalleryTheme {
                HomeScreen(
                    access = LibraryAccess(
                        images = PermissionState.Full,
                        videos = PermissionState.Full,
                        audio = PermissionState.Denied,
                    ),
                    counts = MediaCounts(images = 20, videos = 4, music = null, otherAudio = null),
                    audioScanningEnabled = false,
                    loading = false,
                    failed = false,
                    sdkInt = 34,
                    onSelectMore = {},
                    onAllowAll = {},
                    onAllowImages = {},
                    onAllowVideos = {},
                    onTurnOnAudio = {},
                    onOpenSettings = {},
                    onRetry = {},
                    scan = ScanProgress(phase = ScanPhase.Completed, byType = emptyList(), detail = null),
                    onStartScan = {},
                    onCancelScan = {},
                    hiddenCategories = homeTiles.toSet(),
                )
            }
        }
        compose.onNodeWithText("Every list is turned off in Settings.").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("All clear. Nothing is waiting.").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Nudity: 0").assertCountEquals(0)
    }

    @Test
    fun settingsTogglesListsAndPicksAStrictness() {
        val shown = mutableListOf<Pair<MediaCategory, Boolean>>()
        val picked = mutableListOf<NudityStrictness>()
        var backs = 0
        compose.setContent {
            GalleryTheme {
                ReviewSettingsScreen(
                    hiddenCategories = setOf(MediaCategory.People),
                    nudityStrictness = NudityStrictness.Balanced,
                    rescorePending = false,
                    onCategoryShown = { category, on -> shown += category to on },
                    onNudityStrictness = { level -> picked += level },
                    onBack = { backs += 1 },
                )
            }
        }
        compose.onNodeWithText("Nudity").assertIsOn()
        compose.onNodeWithText("People").assertIsOff()
        compose.onNodeWithText("Nudity").performClick()
        compose.onNodeWithText("People").performClick()
        assertEquals(
            listOf(MediaCategory.Sensitive to false, MediaCategory.People to true),
            shown,
        )

        compose.onNodeWithText("Balanced", substring = true).assertIsSelected()
        compose.onNodeWithText("Strict", substring = true).performScrollTo().assertIsNotSelected()
        compose.onNodeWithText("Strict", substring = true).performClick()
        assertEquals(listOf(NudityStrictness.Strict), picked)
        compose.onAllNodesWithText("Your lists still use the previous setting", substring = true)
            .assertCountEquals(0)

        compose.onNodeWithText("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun thePeopleFilterPicksWomenOrMenAndTheirSwitchesAreNotListed() {
        var hidden by mutableStateOf(setOf(MediaCategory.Women, MediaCategory.Men))
        compose.setContent {
            GalleryTheme {
                ReviewSettingsScreen(
                    hiddenCategories = hidden,
                    nudityStrictness = NudityStrictness.Balanced,
                    rescorePending = false,
                    onCategoryShown = { category, on -> hidden = if (on) hidden - category else hidden + category },
                    onNudityStrictness = {},
                    onBack = {},
                )
            }
        }
        // The Women and Men lists are picked here, not with a switch.
        compose.onAllNodesWithText("Women").assertCountEquals(0)
        compose.onAllNodesWithText("Men").assertCountEquals(0)
        compose.onNodeWithText("Off").performScrollTo().assertIsSelected()

        compose.onNodeWithText("Pictures of women").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(setOf(MediaCategory.Men), hidden)
        compose.onNodeWithText("Pictures of women").assertIsSelected()

        compose.onNodeWithText("Pictures of men").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(setOf(MediaCategory.Women), hidden)

        compose.onNodeWithText("Off").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(setOf(MediaCategory.Women, MediaCategory.Men), hidden)
    }

    @Test
    fun settingsOpensTheOpenSourceNotices() {
        var opened = 0
        compose.setContent {
            GalleryTheme {
                ReviewSettingsScreen(
                    hiddenCategories = emptySet(),
                    nudityStrictness = NudityStrictness.Balanced,
                    rescorePending = false,
                    onCategoryShown = { _, _ -> },
                    onNudityStrictness = {},
                    onBack = {},
                    onOpenNotices = { opened += 1 },
                )
            }
        }
        compose.onNodeWithText("Open-source notices").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun noticesScreenShowsTheBundledNoticesFile() {
        var backs = 0
        compose.setContent {
            GalleryTheme {
                NoticesRoute(onBack = { backs += 1 })
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Marqo nsfw-image-detection-384", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Apache License", substring = true).assertExists()
        compose.onNodeWithText("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun aPendingStrictnessTellsTheUserToScanAgain() {
        compose.setContent {
            GalleryTheme {
                ReviewSettingsScreen(
                    hiddenCategories = emptySet(),
                    nudityStrictness = NudityStrictness.Strict,
                    rescorePending = true,
                    onCategoryShown = { _, _ -> },
                    onNudityStrictness = {},
                    onBack = {},
                )
            }
        }
        compose.onNodeWithText("Strict", substring = true).assertIsSelected()
        compose.onNodeWithText("Your lists still use the previous setting", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun rescanEverythingAsksFirst() {
        var asked = 0
        compose.setContent {
            GalleryTheme {
                ReviewSettingsScreen(
                    hiddenCategories = emptySet(),
                    nudityStrictness = NudityStrictness.Balanced,
                    rescorePending = false,
                    onCategoryShown = { _, _ -> },
                    onNudityStrictness = {},
                    onBack = {},
                    onRescanEverything = { asked += 1 },
                )
            }
        }
        compose.onNodeWithText("Rescan everything").performScrollTo().performClick()
        compose.onNodeWithText("Rescan everything?").assertIsDisplayed()
        compose.onNodeWithText("including items you kept", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, asked)

        compose.onNodeWithText("Rescan everything").performScrollTo().performClick()
        compose.onNodeWithText("Rescan").performClick()
        assertEquals(1, asked)
    }

    @Test
    fun rescanEverythingIsOffWhileAScanRuns() {
        compose.setContent {
            GalleryTheme {
                ReviewSettingsScreen(
                    hiddenCategories = emptySet(),
                    nudityStrictness = NudityStrictness.Balanced,
                    rescorePending = false,
                    onCategoryShown = { _, _ -> },
                    onNudityStrictness = {},
                    onBack = {},
                    scanRunning = true,
                )
            }
        }
        compose.onNodeWithText("Rescan everything").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("A scan is running", substring = true).assertIsDisplayed()
    }
}
