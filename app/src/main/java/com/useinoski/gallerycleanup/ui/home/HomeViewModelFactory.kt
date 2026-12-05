package com.useinoski.gallerycleanup.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.useinoski.gallerycleanup.data.RoomScanResultStore
import com.useinoski.gallerycleanup.media.MediaStoreMediaRepository
import com.useinoski.gallerycleanup.media.category.OldItemMonths
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.prefs.GALLERY_PREFS
import com.useinoski.gallerycleanup.prefs.GalleryPreferences
import com.useinoski.gallerycleanup.scan.ScanRuntime
import com.useinoski.gallerycleanup.scan.WorkManagerScanControls
import java.time.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest

@OptIn(ExperimentalCoroutinesApi::class)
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
                    // A new Old items window in settings restarts the count query.
                    flaggedCounts = preferences.observeOldItemMonths()
                        .flatMapLatest { months -> observeHomePendingCounts(store, months) },
                    settings = preferences,
                ) as T
            }
            error("Unknown ViewModel: $modelClass")
        }
    }
}

/**
 * Uses the same source as the review routes opened from Home: membership in
 * `item_category`. Every tile, Music and OtherAudio included, counts the
 * list that opens when it is tapped. Old items and Big files come from their
 * own queries on `media_item` (the same ones their review lists use), so the
 * scanner's stored `old-items` rows are not counted.
 */
internal fun observeHomePendingCounts(
    store: RoomScanResultStore,
    oldItemMonths: OldItemMonths = OldItemMonths.Six,
    clock: Clock = Clock.systemDefaultZone(),
): Flow<HomeTileCounts> = combine(
    store.observePendingMediaCategoryCounts(),
    store.observePendingOldItemsCount(oldItemMonths.months, clock),
    store.observePendingBigFilesCount(),
) { media, old, big ->
    val counts = homeTiles.associateWith(media::getValue) +
        mapOf(MediaCategory.OldItems to old, MediaCategory.BigFiles to big)
    HomeTileCounts(pending = counts)
}
