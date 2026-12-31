package com.useinoski.gallerycleanup.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.useinoski.gallerycleanup.media.MediaCounts
import com.useinoski.gallerycleanup.media.MediaRepository
import com.useinoski.gallerycleanup.media.ReadableMedia
import com.useinoski.gallerycleanup.model.LibraryAccess
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.ScanProgress
import com.useinoski.gallerycleanup.model.ScanRun
import com.useinoski.gallerycleanup.prefs.AudioScanStore
import com.useinoski.gallerycleanup.prefs.MemoryVideoScanStore
import com.useinoski.gallerycleanup.prefs.OnboardingStore
import com.useinoski.gallerycleanup.prefs.VideoScanStore
import com.useinoski.gallerycleanup.scan.ScanControls
import com.useinoski.gallerycleanup.scan.scanAppearsRunning
import com.useinoski.gallerycleanup.settings.MemoryReviewSettings
import com.useinoski.gallerycleanup.settings.NudityStrictness
import com.useinoski.gallerycleanup.settings.ReviewSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AppUiState(
    val showOnboarding: Boolean,
    val access: LibraryAccess? = null,
    val audioScanningEnabled: Boolean = false,
    /** The "Scan videos" switch on Home. The next scan reads it once when it starts. */
    val videoScanningEnabled: Boolean = true,
    val counts: MediaCounts = MediaCounts(null, null, null, null),
    val loading: Boolean = true,
    val failed: Boolean = false,
    val scan: ScanProgress = ScanProgress.from(ScanRun.IDLE),
    val scanWorkActive: Boolean = false,
    val flaggedCounts: HomeTileCounts = emptyHomeTileCounts(),
    /** Items on the Kept page. */
    val keptCount: Int = 0,
    val hiddenCategories: Set<MediaCategory> = emptySet(),
    val nudityStrictness: NudityStrictness = NudityStrictness.DEFAULT,
    /** The stored lists still use another strictness. The next scan rescores photos. */
    val nudityRescorePending: Boolean = false,
) {
    /** Home tiles the user has not turned off, in Home order. */
    val visibleTiles: List<MediaCategory>
        get() = homeTiles.filter { tile -> tile !in hiddenCategories }
}

/**
 * Owns the onboarding flag, the audio opt-in, and the latest counts.
 *
 * It does not read permissions itself. The screen passes a [LibraryAccess]
 * it just read from the Activity. That keeps the Activity out of a type that
 * survives rotation: storing an Activity in a ViewModel is a leak, the same
 * as storing it in a retained fragment.
 *
 * [state] is a StateFlow. Unlike a one-shot callback, it always has a current
 * value, so a new collector (a rotated screen) gets the latest counts immediately.
 *
 * [flaggedCounts] supplies one pending count per Home tile from the same
 * sources as the review lists. The collector writes each emission into
 * [state]. A new screen reads the current value without waiting for a scan write.
 *
 * [settings] holds the review settings screen's choices. Hiding a category
 * changes only what Home shows. The strictness is read by the next scan, in
 * the worker, so [AppUiState.nudityRescorePending] is re-read whenever the
 * scan progress or the work state changes: that is when a finished rescore
 * clears it.
 */
class HomeViewModel(
    private val repository: MediaRepository,
    private val onboardingStore: OnboardingStore,
    private val audioScanStore: AudioScanStore,
    private val scans: ScanControls,
    private val flaggedCounts: Flow<HomeTileCounts> = flowOf(emptyHomeTileCounts()),
    private val settings: ReviewSettingsStore = MemoryReviewSettings(),
    private val videoScanStore: VideoScanStore = MemoryVideoScanStore(),
    private val keptCount: Flow<Int> = flowOf(0),
) : ViewModel() {

    private val _state = MutableStateFlow(
        AppUiState(
            showOnboarding = !onboardingStore.isComplete(),
            audioScanningEnabled = audioScanStore.isEnabled(),
            videoScanningEnabled = videoScanStore.isVideoScanEnabled(),
            hiddenCategories = settings.hiddenCategories(),
            nudityStrictness = settings.nudityStrictness(),
            nudityRescorePending = rescorePending(),
        ),
    )
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            scans.progress.collect { progress ->
                _state.update { current ->
                    current.copy(scan = progress, nudityRescorePending = rescorePending())
                }
            }
        }
        viewModelScope.launch {
            scans.workActive.collect { active ->
                // The worker records the new strictness after the run is
                // saved Completed, so the progress emission can arrive
                // first. The work ending is the later signal.
                _state.update { current ->
                    current.copy(scanWorkActive = active, nudityRescorePending = rescorePending())
                }
            }
        }
        viewModelScope.launch {
            flaggedCounts.collect { counts ->
                _state.update { current -> current.copy(flaggedCounts = counts) }
            }
        }
        viewModelScope.launch {
            keptCount.collect { count ->
                _state.update { current -> current.copy(keptCount = count) }
            }
        }
        // No scan is enqueued here. A Running row with no work is the upgrade
        // case: the previous process died mid-scan, and Cancel used to do
        // nothing because there was no WorkManager request to cancel.
        viewModelScope.launch {
            scans.settleIfIdle(scans.workActive.first())
        }
    }

    fun startScan() {
        scans.start()
    }

    /**
     * Settings > Rescan everything. Ignored while a scan is running: the
     * running pass already read its settings, and a reset under it would be
     * overwritten when it saves. Settings disables the button then.
     */
    fun startFullRescan() {
        val current = _state.value
        if (scanAppearsRunning(current.scan.phase, current.scanWorkActive)) return
        viewModelScope.launch { scans.startFullRescan() }
    }

    fun cancelScan() {
        scans.cancel()
        // The worker records Cancelled when its coroutine stops. If no worker
        // is alive, that write never happens. Do it here as well. While the
        // WorkInfo is still active the screen keeps showing Cancel.
        viewModelScope.launch { scans.settleIfIdle(workActive = false) }
    }

    /**
     * The notification shade pauses the activity and, on some phones, stops
     * it. The scan is not cancelled.
     */
    fun onHostPaused() = Unit

    fun completeOnboarding() {
        onboardingStore.setComplete()
        _state.update { current -> current.copy(showOnboarding = false) }
    }

    fun setAudioScanningEnabled(enabled: Boolean) {
        audioScanStore.setEnabled(enabled)
        _state.update { current -> current.copy(audioScanningEnabled = enabled) }
    }

    /** Takes effect on the next scan; a running scan keeps its choice. */
    fun setVideoScanningEnabled(enabled: Boolean) {
        videoScanStore.setVideoScanEnabled(enabled)
        _state.update { current -> current.copy(videoScanningEnabled = enabled) }
    }

    fun setCategoryShown(category: MediaCategory, shown: Boolean) {
        settings.setCategoryShown(category, shown)
        _state.update { current -> current.copy(hiddenCategories = settings.hiddenCategories()) }
    }

    /** Takes effect on the next scan. Nothing is rescanned from here. */
    fun setNudityStrictness(strictness: NudityStrictness) {
        settings.setNudityStrictness(strictness)
        _state.update { current ->
            current.copy(nudityStrictness = strictness, nudityRescorePending = rescorePending())
        }
    }

    private fun rescorePending(): Boolean =
        settings.nudityStrictness() != settings.scoredNudityStrictness()

    fun refresh(access: LibraryAccess) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val audioEnabled = audioScanStore.isEnabled()
            val readable = ReadableMedia(
                images = access.images.canRead,
                videos = access.videos.canRead,
                audio = access.audio.canRead && audioEnabled,
            )
            _state.update { current ->
                current.copy(access = access, audioScanningEnabled = audioEnabled, loading = true, failed = false)
            }
            if (!readable.images && !readable.videos && !readable.audio) {
                _state.update { current ->
                    current.copy(
                        counts = MediaCounts(null, null, null, null),
                        loading = false,
                    )
                }
                return@launch
            }
            try {
                val counts = repository.count(readable)
                _state.update { current ->
                    current.copy(counts = counts, loading = false, failed = false)
                }
            } catch (cancelled: CancellationException) {
                // CancellationException extends Exception. Swallowing it here
                // would break coroutine cancellation and look like a hung load.
                throw cancelled
            } catch (_: Exception) {
                _state.update { current ->
                    current.copy(loading = false, failed = true)
                }
            }
        }
    }
}

/** Every Home tile, all zeros. Room replaces this once a collector starts. */
fun emptyHomeTileCounts(): HomeTileCounts =
    HomeTileCounts(pending = homeTiles.associateWith { 0 })
