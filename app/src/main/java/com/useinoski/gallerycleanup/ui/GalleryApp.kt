package com.useinoski.gallerycleanup.ui

import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.useinoski.gallerycleanup.R
import com.useinoski.gallerycleanup.media.AccessRequest
import com.useinoski.gallerycleanup.media.AudioScanRequest
import com.useinoski.gallerycleanup.media.audioScanRequest
import com.useinoski.gallerycleanup.media.permissionsToRequest
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.PermissionState
import com.useinoski.gallerycleanup.permission.DevicePermissionReader
import com.useinoski.gallerycleanup.permission.openAppSettings
import com.useinoski.gallerycleanup.prefs.GalleryPreferences
import com.useinoski.gallerycleanup.prefs.GALLERY_PREFS
import com.useinoski.gallerycleanup.review.KeptRoute
import com.useinoski.gallerycleanup.review.ReviewRoute
import com.useinoski.gallerycleanup.scan.scanAppearsRunning
import com.useinoski.gallerycleanup.ui.home.HomeScreen
import com.useinoski.gallerycleanup.ui.home.HomeViewModel
import com.useinoski.gallerycleanup.ui.navigation.GalleryDestination
import com.useinoski.gallerycleanup.ui.navigation.galleryDestination
import com.useinoski.gallerycleanup.ui.onboarding.OnboardingScreen
import com.useinoski.gallerycleanup.ui.permission.PermissionGate
import com.useinoski.gallerycleanup.ui.settings.NoticesRoute
import com.useinoski.gallerycleanup.ui.settings.ReviewSettingsScreen

/**
 * Switches onboarding, the permission explanation, and the counts.
 *
 * `rememberLauncherForActivityResult` is the Compose form of
 * `registerForActivityResult`. It has to run on every composition, not inside
 * the click handler. Registering a launcher from a click is the same bug as
 * calling `registerForActivityResult` after the Activity is started: the
 * registration is lost or the app crashes.
 *
 * The launcher is created here and the screens only receive lambdas. The
 * screens do not know how a permission is requested. That split is what makes
 * them testable without a permission dialog.
 */
@Composable
fun GalleryApp(
    viewModel: HomeViewModel,
    reader: DevicePermissionReader,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The one route into ReviewRoute. Null is home. The MediaCategory id is
    // saved so a rotation stays on the category the user opened. Only Home
    // tiles the user has not turned off can be opened; any other saved id
    // falls back to Home.
    var reviewCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
    // True when the list was opened from Start clearing: it opens one photo
    // at a time instead of the grid.
    var reviewOneAtATime by rememberSaveable { mutableStateOf(false) }
    // The page of kept items, opened from Home.
    var keptOpen by rememberSaveable { mutableStateOf(false) }
    // The review settings screen, opened from Home. Saved for rotation like
    // the review route. It is not its own activity, so back is handled here.
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    // Open-source notices, opened from Settings. Back returns to Settings.
    var noticesOpen by rememberSaveable { mutableStateOf(false) }
    val activity = LocalActivity.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        reader.onResult(result.keys)
        viewModel.refresh(reader.snapshot())
    }

    LifecycleResumeEffect(reader) {
        viewModel.refresh(reader.snapshot())
        onPauseOrDispose { viewModel.onHostPaused() }
    }

    fun launch(permissions: List<String>) {
        if (permissions.isEmpty() || activity == null) return
        reader.onRequest()
        launcher.launch(permissions.toTypedArray())
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        val destination = galleryDestination(state.showOnboarding, state.access)
        val body: @Composable () -> Unit = {
            when (destination) {
                GalleryDestination.Loading -> LoadingScreen()
                GalleryDestination.Onboarding -> OnboardingScreen(
                    onContinue = {
                        viewModel.completeOnboarding()
                        viewModel.refresh(reader.snapshot())
                    },
                )
                is GalleryDestination.Permission -> PermissionGate(
                    access = destination.access,
                    onAllowPhotos = {
                        launch(
                            permissionsToRequest(
                                Build.VERSION.SDK_INT,
                                destination.access,
                                AccessRequest.PhotosAndVideos,
                            ),
                        )
                    },
                    onOpenSettings = { activity?.openAppSettings() },
                )
                is GalleryDestination.Home -> {
                    val access = destination.access
                    val sdk = Build.VERSION.SDK_INT
                    // A list turned off in settings cannot be opened, even
                    // from a saved id.
                    val openReview = reviewCategoryId
                        ?.let { id -> MediaCategory.fromId(id) }
                        ?.takeIf { category -> category in state.visibleTiles }
                    if (settingsOpen && noticesOpen) {
                        BackHandler { noticesOpen = false }
                        NoticesRoute(onBack = { noticesOpen = false })
                    } else if (settingsOpen) {
                        BackHandler { settingsOpen = false }
                        ReviewSettingsScreen(
                            hiddenCategories = state.hiddenCategories,
                            nudityStrictness = state.nudityStrictness,
                            rescorePending = state.nudityRescorePending,
                            onCategoryShown = viewModel::setCategoryShown,
                            onNudityStrictness = viewModel::setNudityStrictness,
                            onBack = { settingsOpen = false },
                            onOpenNotices = { noticesOpen = true },
                            scanRunning = scanAppearsRunning(state.scan.phase, state.scanWorkActive),
                            onRescanEverything = {
                                viewModel.startFullRescan()
                                // Back to Home, where the scan's progress shows.
                                settingsOpen = false
                            },
                        )
                    } else if (keptOpen) {
                        KeptRoute(onBack = { keptOpen = false })
                    } else if (openReview != null) {
                        // A fresh screen per list, so the next list does not
                        // start where the last one was scrolled to.
                        key(openReview) {
                            ReviewRoute(
                                category = openReview,
                                onBack = { reviewCategoryId = null },
                                startOneAtATime = reviewOneAtATime,
                                next = state.flaggedCounts.nextToClear(openReview, state.visibleTiles),
                                onOpenNext = { category -> reviewCategoryId = category.id },
                            )
                        }
                    } else {
                        HomeScreen(
                            access = access,
                            counts = state.counts,
                            audioScanningEnabled = state.audioScanningEnabled,
                            loading = state.loading,
                            failed = state.failed,
                            sdkInt = sdk,
                            onSelectMore = {
                                launch(permissionsToRequest(sdk, access, AccessRequest.SelectMore))
                            },
                            onAllowAll = { activity?.openAppSettings() },
                            onAllowImages = {
                                if (access.images is PermissionState.PermanentlyDenied) {
                                    activity?.openAppSettings()
                                } else {
                                    launch(permissionsToRequest(sdk, access, AccessRequest.Images))
                                }
                            },
                            onAllowVideos = {
                                if (access.videos is PermissionState.PermanentlyDenied) {
                                    activity?.openAppSettings()
                                } else {
                                    launch(permissionsToRequest(sdk, access, AccessRequest.Videos))
                                }
                            },
                            onTurnOnAudio = {
                                when (val action = audioScanRequest(sdk, access)) {
                                    is AudioScanRequest.AskPermission -> {
                                        viewModel.setAudioScanningEnabled(true)
                                        launch(action.permissions)
                                    }
                                    AudioScanRequest.AlreadyAllowed -> {
                                        viewModel.setAudioScanningEnabled(true)
                                        viewModel.refresh(reader.snapshot())
                                    }
                                    AudioScanRequest.OpenSettings -> activity?.openAppSettings()
                                    AudioScanRequest.NeedPhotoAccessFirst -> Unit
                                }
                            },
                            onOpenSettings = { activity?.openAppSettings() },
                            onRetry = { viewModel.refresh(reader.snapshot()) },
                            scan = state.scan,
                            workActive = state.scanWorkActive,
                            onStartScan = { viewModel.startScan() },
                            onCancelScan = { viewModel.cancelScan() },
                            flaggedCounts = state.flaggedCounts,
                            onOpenReview = { category ->
                                reviewOneAtATime = false
                                reviewCategoryId = category.id
                            },
                            onStartClearing = { category ->
                                reviewOneAtATime = true
                                reviewCategoryId = category.id
                            },
                            hiddenCategories = state.hiddenCategories,
                            onOpenReviewSettings = { settingsOpen = true },
                            videoScanningEnabled = state.videoScanningEnabled,
                            onVideoScanningChange = viewModel::setVideoScanningEnabled,
                            keptCount = state.keptCount,
                            onOpenKept = { keptOpen = true },
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().padding(padding)) {
            body()
        }
    }
}

@Composable
fun rememberPermissionReader(): DevicePermissionReader {
    val activity = LocalActivity.current
        ?: error("GalleryApp must be hosted by an Activity")
    return remember(activity) {
        val preferences = GalleryPreferences(
            activity.getSharedPreferences(GALLERY_PREFS, Context.MODE_PRIVATE),
        )
        DevicePermissionReader(activity, preferences)
    }
}

@Composable
private fun LoadingScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(12.dp))
        Text(text = stringResource(R.string.loading_title), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(20.dp))
        LinearProgressIndicator()
    }
}
