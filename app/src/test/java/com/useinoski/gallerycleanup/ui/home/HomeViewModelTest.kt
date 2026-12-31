package com.useinoski.gallerycleanup.ui.home

import com.useinoski.gallerycleanup.media.MediaCounts
import com.useinoski.gallerycleanup.media.IdPage
import com.useinoski.gallerycleanup.media.IdPageRequest
import com.useinoski.gallerycleanup.media.MediaPage
import com.useinoski.gallerycleanup.media.MediaPageRequest
import com.useinoski.gallerycleanup.media.MediaRepository
import com.useinoski.gallerycleanup.media.ReadableMedia
import com.useinoski.gallerycleanup.media.ScanCountRequest
import com.useinoski.gallerycleanup.media.ScanPage
import com.useinoski.gallerycleanup.media.ScanPageRequest
import com.useinoski.gallerycleanup.model.LibraryAccess
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.model.PermissionState
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.model.ScanProgress
import com.useinoski.gallerycleanup.model.TypeProgress
import com.useinoski.gallerycleanup.scan.ScanControls
import com.useinoski.gallerycleanup.settings.MemoryReviewSettings
import com.useinoski.gallerycleanup.settings.NudityStrictness
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.useinoski.gallerycleanup.prefs.AudioScanStore
import com.useinoski.gallerycleanup.prefs.MemoryVideoScanStore
import com.useinoski.gallerycleanup.prefs.OnboardingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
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
    fun completingOnboardingDoesNotReadTheLibrary() {
        val repository = FakeMediaRepository()
        val viewModel = HomeViewModel(repository, MemoryOnboarding(complete = false), MemoryAudio(false), FakeScans())
        assertTrue(viewModel.state.value.showOnboarding)
        viewModel.completeOnboarding()
        assertFalse(viewModel.state.value.showOnboarding)
        assertEquals(0, repository.calls)
    }

    @Test
    fun fullAccessCountsImagesAndVideosButNotAudioUntilOptIn() {
        val repository = FakeMediaRepository(MediaCounts(images = 12, videos = 3, music = 8, otherAudio = 1))
        val audio = MemoryAudio(enabled = false)
        val viewModel = HomeViewModel(repository, MemoryOnboarding(complete = true), audio, FakeScans())
        viewModel.refresh(fullAccess())
        assertEquals(12, viewModel.state.value.counts.images)
        assertEquals(3, viewModel.state.value.counts.videos)
        assertNull(viewModel.state.value.counts.music)
        assertFalse(repository.lastReadable!!.audio)
        assertFalse(viewModel.state.value.loading)

        viewModel.setAudioScanningEnabled(true)
        viewModel.refresh(fullAccess())
        assertEquals(8, viewModel.state.value.counts.music)
        assertEquals(1, viewModel.state.value.counts.otherAudio)
        assertTrue(repository.lastReadable!!.audio)
    }

    @Test
    fun theScanVideosSwitchIsStoredAndShown() {
        val store = MemoryVideoScanStore(enabled = true)
        val viewModel = HomeViewModel(
            FakeMediaRepository(MediaCounts(images = 1, videos = 1, music = 0, otherAudio = 0)),
            MemoryOnboarding(true),
            MemoryAudio(false),
            FakeScans(),
            videoScanStore = store,
        )
        assertTrue(viewModel.state.value.videoScanningEnabled)

        viewModel.setVideoScanningEnabled(false)
        assertFalse(viewModel.state.value.videoScanningEnabled)
        assertFalse(store.isVideoScanEnabled())
    }

    @Test
    fun partialImagesAreCountedAndDeniedVideoIsLeftNull() {
        val repository = FakeMediaRepository(MediaCounts(images = 2, videos = 9, music = 0, otherAudio = 0))
        val viewModel = HomeViewModel(repository, MemoryOnboarding(true), MemoryAudio(false), FakeScans())
        viewModel.refresh(
            LibraryAccess(
                images = PermissionState.Partial,
                videos = PermissionState.Denied,
                audio = PermissionState.Denied,
            ),
        )
        assertTrue(repository.lastReadable!!.images)
        assertFalse(repository.lastReadable!!.videos)
        assertEquals(2, viewModel.state.value.counts.images)
        assertNull(viewModel.state.value.counts.videos)
    }

    @Test
    fun noGrantSkipsTheRepository() {
        val repository = FakeMediaRepository()
        val viewModel = HomeViewModel(repository, MemoryOnboarding(true), MemoryAudio(true), FakeScans())
        viewModel.refresh(
            LibraryAccess(
                images = PermissionState.PermanentlyDenied,
                videos = PermissionState.PermanentlyDenied,
                audio = PermissionState.PermanentlyDenied,
            ),
        )
        assertEquals(0, repository.calls)
        assertNull(viewModel.state.value.counts.images)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun repositoryFailureIsReportedWithoutClearingTheGrant() {
        val repository = FakeMediaRepository(error = IllegalStateException("disk"))
        val viewModel = HomeViewModel(repository, MemoryOnboarding(true), MemoryAudio(false), FakeScans())
        val access = fullAccess()
        viewModel.refresh(access)
        assertTrue(viewModel.state.value.failed)
        assertEquals(access, viewModel.state.value.access)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun openingHomeDoesNotStartAScan() {
        val scans = FakeScans()
        HomeViewModel(FakeMediaRepository(), MemoryOnboarding(true), MemoryAudio(false), scans)
        assertEquals(0, scans.starts)
        assertEquals(0, scans.cancels)
        assertEquals(listOf(false), scans.settled)
    }

    @Test
    fun pausingTheHostDoesNotCancelTheScan() {
        val scans = FakeScans()
        val viewModel = HomeViewModel(FakeMediaRepository(), MemoryOnboarding(true), MemoryAudio(false), scans)
        viewModel.startScan()
        viewModel.onHostPaused()
        assertEquals(1, scans.starts)
        assertEquals(0, scans.cancels)
    }

    @Test
    fun scanProgressArrivesOnTheHomeStateAndTheButtonsDelegate() {
        val scans = FakeScans()
        val viewModel = HomeViewModel(FakeMediaRepository(), MemoryOnboarding(true), MemoryAudio(false), scans)
        assertEquals(ScanPhase.Idle, viewModel.state.value.scan.phase)
        scans.publish(
            ScanProgress(
                phase = ScanPhase.Running,
                byType = listOf(TypeProgress(MediaType.Image, scanned = 4, total = 10)),
                detail = null,
            ),
        )
        assertEquals(4, viewModel.state.value.scan.scanned)
        assertEquals(10, viewModel.state.value.scan.total)
        viewModel.startScan()
        viewModel.cancelScan()
        assertEquals(1, scans.starts)
        assertEquals(1, scans.cancels)
        assertTrue(scans.settled.contains(false))
    }

    @Test
    fun rescanEverythingDelegatesAndIsIgnoredWhileAScanRuns() {
        val scans = FakeScans()
        val viewModel = HomeViewModel(FakeMediaRepository(), MemoryOnboarding(true), MemoryAudio(false), scans)
        viewModel.startFullRescan()
        assertEquals(1, scans.fullRescans)

        scans.setWorkActive(true)
        viewModel.startFullRescan()
        assertEquals(1, scans.fullRescans)

        scans.setWorkActive(false)
        scans.publish(ScanProgress(phase = ScanPhase.Running, byType = emptyList(), detail = null))
        viewModel.startFullRescan()
        assertEquals(1, scans.fullRescans)
    }

    @Test
    fun queuedWorkStaysActiveWhenTheStoredPhaseSaysCancelled() {
        val scans = FakeScans()
        val viewModel = HomeViewModel(FakeMediaRepository(), MemoryOnboarding(true), MemoryAudio(false), scans)
        scans.publish(
            ScanProgress(
                phase = ScanPhase.Cancelled,
                byType = listOf(TypeProgress(MediaType.Image, scanned = 4, total = 10)),
                detail = null,
            ),
        )
        scans.setWorkActive(true)
        assertTrue(viewModel.state.value.scanWorkActive)
        assertEquals(ScanPhase.Cancelled, viewModel.state.value.scan.phase)
        assertEquals(4, viewModel.state.value.scan.scanned)
    }

    @Test
    fun flaggedCountsArriveOnTheHomeState() {
        val counts = MutableStateFlow(emptyHomeTileCounts())
        val viewModel = HomeViewModel(
            FakeMediaRepository(),
            MemoryOnboarding(true),
            MemoryAudio(false),
            FakeScans(),
            counts,
        )
        assertEquals(0, viewModel.state.value.flaggedCounts[MediaCategory.People])
        counts.value = HomeTileCounts(
            pending = homeTiles.associateWith { category ->
                when (category) {
                    MediaCategory.People -> 4
                    MediaCategory.Sensitive -> 1
                    MediaCategory.Music -> 3
                    MediaCategory.OtherAudio -> 2
                    else -> 0
                }
            },
        )
        assertEquals(4, viewModel.state.value.flaggedCounts[MediaCategory.People])
        assertEquals(1, viewModel.state.value.flaggedCounts[MediaCategory.Sensitive])
        assertEquals(3, viewModel.state.value.flaggedCounts[MediaCategory.Music])
        assertEquals(2, viewModel.state.value.flaggedCounts[MediaCategory.OtherAudio])
        assertEquals(10, viewModel.state.value.flaggedCounts.totalIn(homeTiles))
        assertEquals(8, viewModel.state.value.flaggedCounts.totalIn(homeTiles.toClear()))
    }

    @Test
    fun theNextListIsTheOneAfterThenFromTheTopAndNeverOtherAudio() {
        val waiting = setOf(MediaCategory.Sensitive, MediaCategory.People, MediaCategory.OtherAudio)
        val counts = HomeTileCounts(pending = homeTiles.associateWith { tile -> if (tile in waiting) 2 else 0 })
        assertEquals(MediaCategory.People, counts.nextToClear(MediaCategory.Sensitive, homeTiles))
        assertEquals(MediaCategory.Sensitive, counts.nextToClear(MediaCategory.People, homeTiles))
        assertEquals(MediaCategory.Sensitive, counts.nextToClear(MediaCategory.OtherAudio, homeTiles))
        val hidden = homeTiles - MediaCategory.People
        assertNull(counts.nextToClear(MediaCategory.Sensitive, hidden))
    }

    @Test
    fun theKeptCountFollowsTheStore() {
        val kept = MutableStateFlow(0)
        val viewModel = HomeViewModel(
            FakeMediaRepository(),
            MemoryOnboarding(true),
            MemoryAudio(false),
            FakeScans(),
            keptCount = kept,
        )
        kept.value = 7
        assertEquals(7, viewModel.state.value.keptCount)
    }

    @Test
    fun hidingAListRemovesItsTileAndKeepsTheSetting() {
        val settings = MemoryReviewSettings(hidden = setOf(MediaCategory.Experimental))
        val viewModel = HomeViewModel(
            FakeMediaRepository(),
            MemoryOnboarding(complete = true),
            MemoryAudio(false),
            FakeScans(),
            settings = settings,
        )
        assertFalse(MediaCategory.Experimental in viewModel.state.value.visibleTiles)

        viewModel.setCategoryShown(MediaCategory.People, shown = false)
        viewModel.setCategoryShown(MediaCategory.Experimental, shown = true)

        assertEquals(setOf(MediaCategory.People), settings.hiddenCategories())
        assertEquals(setOf(MediaCategory.People), viewModel.state.value.hiddenCategories)
        assertEquals(homeTiles - MediaCategory.People, viewModel.state.value.visibleTiles)
    }

    @Test
    fun aNewStrictnessIsPendingUntilAScanRecordsIt() {
        val settings = MemoryReviewSettings()
        val scans = FakeScans()
        val viewModel = HomeViewModel(
            FakeMediaRepository(),
            MemoryOnboarding(complete = true),
            MemoryAudio(false),
            scans,
            settings = settings,
        )
        assertFalse(viewModel.state.value.nudityRescorePending)

        viewModel.setNudityStrictness(NudityStrictness.Strict)
        assertEquals(NudityStrictness.Strict, viewModel.state.value.nudityStrictness)
        assertEquals(NudityStrictness.Strict, settings.nudityStrictness())
        assertTrue(viewModel.state.value.nudityRescorePending)

        // The run is saved Completed before the worker records the level,
        // so that emission alone still shows it pending.
        scans.setWorkActive(true)
        scans.publish(ScanProgress.from(com.useinoski.gallerycleanup.model.ScanRun.IDLE.copy(phase = ScanPhase.Completed)))
        assertTrue(viewModel.state.value.nudityRescorePending)
        // The work ending comes after the record.
        settings.markNudityStrictnessScored(NudityStrictness.Strict)
        scans.setWorkActive(false)
        assertFalse(viewModel.state.value.nudityRescorePending)

        viewModel.setNudityStrictness(NudityStrictness.Balanced)
        assertTrue(viewModel.state.value.nudityRescorePending)
    }

    private fun fullAccess() = LibraryAccess(
        images = PermissionState.Full,
        videos = PermissionState.Full,
        audio = PermissionState.Full,
    )
}

private class FakeMediaRepository(
    private val result: MediaCounts = MediaCounts(0, 0, 0, 0),
    private val error: Throwable? = null,
) : MediaRepository {
    var calls: Int = 0
    var lastReadable: ReadableMedia? = null

    override suspend fun count(readable: ReadableMedia): MediaCounts {
        calls += 1
        lastReadable = readable
        error?.let { throw it }
        // The real repository leaves a collection null when it was not asked to read it.
        return MediaCounts(
            images = if (readable.images) result.images else null,
            videos = if (readable.videos) result.videos else null,
            music = if (readable.audio) result.music else null,
            otherAudio = if (readable.audio) result.otherAudio else null,
        )
    }

    override suspend fun page(request: MediaPageRequest): MediaPage {
        error("pages are not used by the home screen")
    }

    override suspend fun scanPage(request: ScanPageRequest): ScanPage = error("not used")

    override suspend fun countScan(request: ScanCountRequest): Int = error("not used")

    override suspend fun pageIds(request: IdPageRequest): IdPage = error("not used")
}

private class FakeScans : ScanControls {
    private val progressState = MutableStateFlow(ScanProgress.from(com.useinoski.gallerycleanup.model.ScanRun.IDLE))
    private val workState = MutableStateFlow(false)
    override val progress: Flow<ScanProgress> = progressState.asStateFlow()
    override val workActive: Flow<Boolean> = workState.asStateFlow()
    var starts: Int = 0
    var cancels: Int = 0
    val settled = mutableListOf<Boolean>()
    var fullRescans: Int = 0

    override suspend fun startFullRescan() {
        fullRescans += 1
    }

    override fun start() {
        starts += 1
    }

    override fun cancel() {
        cancels += 1
    }

    override suspend fun settleIfIdle(workActive: Boolean) {
        settled += workActive
    }

    fun publish(progress: ScanProgress) {
        progressState.value = progress
    }

    fun setWorkActive(active: Boolean) {
        workState.value = active
    }
}

private class MemoryOnboarding(private var complete: Boolean) : OnboardingStore {
    override fun isComplete(): Boolean = complete
    override fun setComplete() {
        complete = true
    }
}

private class MemoryAudio(private var enabled: Boolean) : AudioScanStore {
    override fun isEnabled(): Boolean = enabled
    override fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
    }
}
