package com.useinoski.gallerycleanup.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.useinoski.gallerycleanup.data.CategoryCounts
import com.useinoski.gallerycleanup.data.RoomScanResultStore
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.media.MediaStoreMediaRepository
import com.useinoski.gallerycleanup.prefs.GALLERY_PREFS
import com.useinoski.gallerycleanup.prefs.GalleryPreferences
import com.useinoski.gallerycleanup.scan.ScanRuntime
import com.useinoski.gallerycleanup.scan.WorkManagerScanControls
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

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
                    scans = WorkManagerScanControls(appContext),
                    flaggedCounts = observeHomePendingCounts(store),
                ) as T
            }
            error("Unknown ViewModel: $modelClass")
        }
    }
}

/** Uses the same category sources as the review routes opened from Home. */
internal fun observeHomePendingCounts(store: RoomScanResultStore): Flow<CategoryCounts> =
    combine(store.observePendingMediaCategoryCounts(), store.observePendingCounts()) { media, scan ->
        CategoryCounts(
            pending = ScanCategory.entries.associateWith { category ->
                when (category) {
                    ScanCategory.Screenshot -> 0
                    else -> homeMediaCategories[category]?.let(media::getValue) ?: scan[category]
                }
            },
        )
    }
