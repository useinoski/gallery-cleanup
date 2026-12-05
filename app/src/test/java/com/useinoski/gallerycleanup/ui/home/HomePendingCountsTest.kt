package com.useinoski.gallerycleanup.ui.home

import com.useinoski.gallerycleanup.data.RoomScanResultStore
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.data.withInMemoryScanResultStoreForTest
import com.useinoski.gallerycleanup.media.category.OldItemMonths
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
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

    @Test
    fun oldItemsAndBigFilesTilesCountTheirOwnLists() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            val clock = Clock.fixed(Instant.parse("2026-11-26T12:00:00Z"), ZoneOffset.UTC)
            suspend fun add(id: Long, added: String, size: Long, vararg categories: MediaCategory) {
                val result = ScanResult(
                    mediaStoreId = id,
                    contentUri = "content://test/media/$id",
                    mediaType = MediaType.Image,
                    category = ScanCategory.Unflagged,
                    confidence = 1f,
                    modelVersion = "test",
                    scannedAtEpochMillis = id,
                )
                store.upsert(listOf(result))
                store.replaceCategories(result.key, categories.toSet())
                store.upsertBatch(
                    listOf(
                        MediaItem(
                            id = id,
                            uri = result.contentUri,
                            type = MediaType.Image,
                            dateAdded = LocalDate.parse(added).atStartOfDay(ZoneOffset.UTC).toEpochSecond(),
                            size = size,
                            path = "DCIM/Camera/$id.jpg",
                            mimeType = "image/jpeg",
                        ),
                    ),
                )
            }
            add(1, "2026-11-20", 120_000_000L)
            add(2, "2026-04-01", 1_000L)
            add(3, "2026-09-01", 1_000L)
            // A stale scanner row: recent file, but item_category says old.
            // The tile must not count it.
            add(4, "2026-11-25", 1_000L, MediaCategory.OldItems)

            val six = observeHomePendingCounts(store, OldItemMonths.Six, clock).first()
            assertEquals(1, six[MediaCategory.OldItems])
            assertEquals(1, six[MediaCategory.BigFiles])
            val one = observeHomePendingCounts(store, OldItemMonths.One, clock).first()
            assertEquals(2, one[MediaCategory.OldItems])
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
            MediaCategory.People to listOf(6L, 5L),
            MediaCategory.Videos to listOf(5L),
            MediaCategory.Music to listOf(7L),
            MediaCategory.OtherAudio to listOf(13L, 12L),
            // No present media_item row is old or big here; see
            // oldItemsAndBigFilesTilesCountTheirOwnLists for those tiles.
            MediaCategory.OldItems to emptyList(),
            MediaCategory.BigFiles to emptyList(),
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
        assertEquals(
            emptyMap<MediaCategory, Int>(),
            mediaCounts.filterKeys { it in categoriesWithoutTiles }.filterValues { it != 0 },
        )
        assertEquals(1, store.observePendingCounts().first()[ScanCategory.Screenshot])
        assertEquals(expectedIds.values.sumOf { it.size }, tiles.flagged)
    }
}
