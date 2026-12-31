package com.useinoski.gallerycleanup.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.useinoski.gallerycleanup.data.RoomScanResultStore
import com.useinoski.gallerycleanup.media.MediaStoreMediaRepository
import com.useinoski.gallerycleanup.prefs.GALLERY_PREFS
import com.useinoski.gallerycleanup.prefs.GalleryPreferences
import com.useinoski.gallerycleanup.scan.ScanRuntime
import com.useinoski.gallerycleanup.scan.WorkManagerScanControls
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

fun homeViewModelFactory(context: Context): ViewModelProvider.Factory {
    val appContext = context.applicationContext
    val preferences = GalleryPreferences(
        appContext.getSharedPreferences(GALLERY_PREFS, Context.MODE_PRIVATE),
    )
    val repository = MediaStoreMediaRepository(appContext.contentResolver)
    val store = ScanRuntime.store(appContext)
    return object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(HomeViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return HomeViewModel(
                    repository = repository,
                    onboardingStore = preferences,
                    audioScanStore = preferences,
                    videoScanStore = preferences,
                    scans = WorkManagerScanControls(appContext),
                    flaggedCounts = observeHomePendingCounts(store),
                    settings = preferences,
                    keptCount = store.observeKeptCount(),
                ) as T
            }
            error("Unknown ViewModel: $modelClass")
        }
    }
}

/**
 * Uses the same source as the review routes opened from Home: membership in
 * `item_category`. Every tile, Music and OtherAudio included, counts the
 * list that opens when it is tapped.
 */
internal fun observeHomePendingCounts(store: RoomScanResultStore): Flow<HomeTileCounts> =
    store.observePendingMediaCategoryCounts().map { media ->
        HomeTileCounts(pending = homeTiles.associateWith(media::getValue))
    }
