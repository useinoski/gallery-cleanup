package com.useinoski.gallerycleanup.ui.home

import com.useinoski.gallerycleanup.data.RoomScanResultStore
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.data.withInMemoryScanResultStoreForTest
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomePendingCountsTest {
    @Test
    fun everyHomeTileCountsTheItemsInItsReviewList() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            assertHomeTileCounts(store)
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun assertHomeTileCounts(store: RoomScanResultStore) {
        suspend fun add(
            id: Long,
            vararg categories: MediaCategory,
            type: MediaType = MediaType.Image,
            scanCategory: ScanCategory = ScanCategory.Unflagged,
        ): ScanResult {
            val result = ScanResult(
                mediaStoreId = id,
                contentUri = "content://test/media/$id",
                mediaType = type,
                category = scanCategory,
                confidence = 1f,
                modelVersion = "test",
                scannedAtEpochMillis = id,
            )
            store.upsert(listOf(result))
            store.replaceCategories(result.key, categories.toSet())
            return result
        }

        // The legacy bucket disagrees with membership. The Home tile should
        // count this image in the same list that opens when it is tapped.
        add(1, MediaCategory.Immodest, scanCategory = ScanCategory.Sensitive)
        add(2, MediaCategory.Sensitive)
        add(3, MediaCategory.Experimental)
        add(4, MediaCategory.Screenshots, scanCategory = ScanCategory.Screenshot)
        add(11, MediaCategory.ChatImages)
        add(5, MediaCategory.People, MediaCategory.Videos, type = MediaType.Video)
        add(6, MediaCategory.People)
        add(7, type = MediaType.Audio, scanCategory = ScanCategory.Audio)
        val kept = add(8, MediaCategory.Immodest)
        store.markKept(listOf(kept.key))
        val failed = add(9, MediaCategory.Sensitive)
        store.recordFailure(failed.key, failed.contentUri)
        val removed = add(10, MediaCategory.People)
        store.upsertBatch(
            listOf(
                MediaItem(
                    id = removed.mediaStoreId,
                    uri = removed.contentUri,
                    type = removed.mediaType,
                    dateAdded = 1L,
                    size = 1L,
                    path = "DCIM/Camera/removed.jpg",
                    mimeType = "image/jpeg",
                ),
            ),
        )
        store.markRemoved(listOf(removed.key))

        val tiles = observeHomePendingCounts(store).first()
        val expectedIds = mapOf(
            ScanCategory.Sensitive to listOf(2L),
            ScanCategory.Immodest to listOf(1L),
            ScanCategory.AlcoholGambling to listOf(3L),
            ScanCategory.People to listOf(6L, 5L),
            ScanCategory.Video to listOf(5L),
        )
        assertEquals(expectedIds.keys, homeMediaCategories.keys)
        homeMediaCategories.forEach { (tile, category) ->
            val pending = store.observePending(category).first()
            assertEquals(tile.name, expectedIds.getValue(tile), pending.map { it.mediaStoreId })
            assertEquals(tile.name, pending.size, tiles[tile])
        }
        val audio = store.observePending(ScanCategory.Audio).first()
        assertEquals(listOf(7L), audio.map { it.mediaStoreId })
        assertEquals(audio.size, tiles[ScanCategory.Audio])

        val mediaCounts = store.observePendingMediaCategoryCounts().first()
        assertEquals(MediaCategory.entries.toSet(), mediaCounts.keys)
        val categoriesWithoutTiles = mediaCounts.keys - homeMediaCategories.values.toSet()
        assertEquals(
            emptyMap<MediaCategory, Int>(),
            mediaCounts.filterKeys { it in categoriesWithoutTiles }.filterValues { it != 0 },
        )
        assertEquals(1, store.observePendingCounts().first()[ScanCategory.Screenshot])
        assertEquals(0, tiles[ScanCategory.Screenshot])
        assertEquals(expectedIds.values.sumOf { it.size } + audio.size, tiles.flagged)
    }
}
