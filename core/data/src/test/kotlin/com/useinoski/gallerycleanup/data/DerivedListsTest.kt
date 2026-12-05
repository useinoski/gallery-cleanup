package com.useinoski.gallerycleanup.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Old items and Big files: lists worked out from `media_item`, not `item_category`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DerivedListsTest {
    private lateinit var database: GalleryDatabase
    private lateinit var store: RoomScanResultStore

    // Today is 26 Nov 2026 in UTC. Six months back is 26 May 2026.
    private val clock: Clock = Clock.fixed(Instant.parse("2026-11-26T12:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            GalleryDatabase::class.java,
        ).allowMainThreadQueries().build()
        store = RoomScanResultStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun oldItemsUseTheWindowOldestFirstAndSkipTheCutoffDay() = runBlocking {
        add(1, added = "2026-05-25") // the day before the cutoff: old
        add(2, added = "2026-05-26") // the cutoff day: not old
        add(3, added = "2025-01-10") // old, and the oldest
        add(4, added = "2026-11-20") // recent
        add(5, added = "1999-12-31") // reset camera clock: never old
        add(6, added = "2027-01-01") // future: never old

        val six = store.observePendingOldItems(months = 6, clock = clock).first()
        assertEquals(listOf(3L, 1L), six.map { it.mediaStoreId })
        assertEquals(2, store.observePendingOldItemsCount(months = 6, clock = clock).first())

        // A shorter window takes effect at once, with no rescan.
        val one = store.observePendingOldItems(months = 1, clock = clock).first()
        assertEquals(listOf(3L, 1L, 2L), one.map { it.mediaStoreId })
        assertEquals(1, store.observePendingOldItemsCount(months = 12, clock = clock).first())
    }

    @Test
    fun keptRemovedAndFailedFilesLeaveTheDerivedLists() = runBlocking {
        add(1, added = "2020-01-01", size = BIG)
        add(2, added = "2020-01-01", size = BIG)
        add(3, added = "2020-01-01", size = BIG)
        add(4, added = "2020-01-01", size = BIG)
        store.markKept(listOf(MediaKey(MediaType.Image, 2)))
        store.markRemoved(listOf(MediaKey(MediaType.Image, 3)))
        store.recordFailure(MediaKey(MediaType.Image, 4), "content://media/external/images/media/4")

        assertEquals(listOf(1L), store.observePendingOldItems(6, clock).first().map { it.mediaStoreId })
        assertEquals(listOf(1L), store.observePendingBigFiles().first().map { it.mediaStoreId })
        assertEquals(1, store.observePendingBigFilesCount().first())
    }

    @Test
    fun bigFilesAreBiggestFirstWithTheirSize() = runBlocking {
        add(1, size = BIG_FILE_MIN_BYTES - 1)
        add(2, size = BIG_FILE_MIN_BYTES, type = MediaType.Video)
        add(3, size = 4_000_000_000L, type = MediaType.Video)
        add(4, size = 2_000_000L)

        val big = store.observePendingBigFiles().first()
        assertEquals(listOf(3L, 2L), big.map { it.mediaStoreId })
        assertEquals(listOf(4_000_000_000L, BIG_FILE_MIN_BYTES), big.map { it.sizeBytes })
        assertEquals(2, store.observePendingBigFilesCount().first())
        // Other lists do not carry a size.
        assertEquals(null, store.observePending(ScanCategory.Unflagged).first().first().sizeBytes)
    }

    @Test
    fun totalSizeAddsStoredSizesAcrossTypes() = runBlocking {
        add(1, size = 100)
        add(2, size = 250, type = MediaType.Video)
        val keys = listOf(
            MediaKey(MediaType.Image, 1),
            MediaKey(MediaType.Video, 2),
            MediaKey(MediaType.Audio, 99), // no row: adds nothing
        )
        assertEquals(350L, store.totalSize(keys))
        assertEquals(0L, store.totalSize(emptyList()))
    }

    private suspend fun add(
        id: Long,
        added: String = "2026-11-25",
        size: Long = 1_000L,
        type: MediaType = MediaType.Image,
    ) {
        val result = sample(id = id, type = type, category = ScanCategory.Unflagged)
        store.upsert(listOf(result))
        store.upsertBatch(
            listOf(
                MediaItem(
                    id = id,
                    uri = result.contentUri,
                    type = type,
                    dateAdded = LocalDate.parse(added).atStartOfDay(ZoneOffset.UTC).toEpochSecond(),
                    size = size,
                    path = "DCIM/Camera/$id.jpg",
                    mimeType = "image/jpeg",
                ),
            ),
        )
    }

    private companion object {
        const val BIG = 100_000_000L
    }
}
