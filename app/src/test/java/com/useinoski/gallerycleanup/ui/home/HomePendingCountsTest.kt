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
        // An anime picture that matched nothing else keeps an Unflagged row.
        add(15, MediaCategory.Anime)
        add(4, MediaCategory.Screenshots, scanCategory = ScanCategory.Screenshot)
        add(11, MediaCategory.ChatImages)
        add(5, MediaCategory.People, MediaCategory.Videos, type = MediaType.Video)
        add(6, MediaCategory.People)
        add(16, MediaCategory.People, MediaCategory.Women)
        add(17, MediaCategory.People, MediaCategory.Men)
        add(7, MediaCategory.Music, type = MediaType.Audio, scanCategory = ScanCategory.Audio)
        add(12, MediaCategory.OtherAudio, type = MediaType.Audio, scanCategory = ScanCategory.Audio)
        add(13, MediaCategory.OtherAudio, type = MediaType.Audio, scanCategory = ScanCategory.Audio)
        // A v1 audio row with no category rows yet. No tile counts it until
        // the rescan files it as Music or OtherAudio.
        add(14, type = MediaType.Audio, scanCategory = ScanCategory.Audio)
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
            MediaCategory.Sensitive to listOf(2L),
            MediaCategory.Immodest to listOf(1L),
            MediaCategory.Experimental to listOf(3L),
            MediaCategory.Anime to listOf(15L),
            MediaCategory.People to listOf(17L, 16L, 6L, 5L),
            MediaCategory.Women to listOf(16L),
            MediaCategory.Men to listOf(17L),
            MediaCategory.Videos to listOf(5L),
            MediaCategory.Music to listOf(7L),
        )
        assertEquals(expectedIds.keys.toList(), homeTiles)
        homeTiles.forEach { tile ->
            val pending = store.observePending(tile).first()
            assertEquals(tile.name, expectedIds.getValue(tile), pending.map { it.mediaStoreId })
            assertEquals(tile.name, pending.size, tiles[tile])
        }

        val mediaCounts = store.observePendingMediaCategoryCounts().first()
        assertEquals(MediaCategory.entries.toSet(), mediaCounts.keys)
        val categoriesWithoutTiles = mediaCounts.keys - homeTiles.toSet()
        // Audio without music is stored, but it is not flagged, so no tile shows it.
        assertEquals(
            mapOf(MediaCategory.OtherAudio to 2),
            mediaCounts.filterKeys { it in categoriesWithoutTiles }.filterValues { it != 0 },
        )
        assertEquals(1, store.observePendingCounts().first()[ScanCategory.Screenshot])
        assertEquals(expectedIds.values.sumOf { it.size }, tiles.totalIn(homeTiles))
    }
}
