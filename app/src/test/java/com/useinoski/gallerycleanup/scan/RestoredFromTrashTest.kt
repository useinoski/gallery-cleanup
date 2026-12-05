package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ReviewStatus
import com.useinoski.gallerycleanup.data.RoomScanResultStore
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.withInMemoryScanResultStoreForTest
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.ui.home.homeTiles
import com.useinoski.gallerycleanup.ui.home.observeHomePendingCounts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoredFromTrashTest {
    private val item = testItem(1)
    private val key = MediaKey(item.type, item.id)
    private val other = testItem(2)
    private val otherKey = MediaKey(other.type, other.id)

    @Test
    fun fileStillInSystemTrashStaysTrashed() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            val observer = observer(store)
            store.upsertBatch(listOf(item))
            observer.onBatch(listOf(item))
            store.markTrashed(listOf(key))

            observer.onBatch(listOf(other))

            assertEquals(setOf(key), store.presentKeys(MediaType.Image).toSet())
            assertTrue(store.keptKeys().isEmpty())
            // With a newer model, only the pending row is eligible for rescan.
            assertEquals(listOf(otherKey), store.keysNeedingRescan("new-model"))
            assertOnlyPeoplePending(store, otherKey)
        }
    }

    @Test
    fun restoredFileGoesBackToPending() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            val observer = observer(store)
            observer.onBatch(listOf(item))
            store.markTrashed(listOf(key))
            assertOnlyPeoplePending(store)

            observer.onBatch(listOf(item))

            assertEquals(ReviewStatus.Pending, store.observePending(MediaCategory.People).first().single().reviewStatus)
            assertOnlyPeoplePending(store, key)
        }
    }

    @Test
    fun keptRowsAreNeverReset() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            val observer = observer(store)
            observer.onBatch(listOf(item, other))
            store.markKept(listOf(key))
            store.markTrashed(listOf(otherKey))

            observer.onBatch(listOf(item, other))

            assertEquals(setOf(key), store.keptKeys())
            assertOnlyPeoplePending(store, otherKey)
        }
    }

    @Test
    fun permanentlyDeletedFileStaysOutOfHomeCountsAndLists() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            val observer = observer(store)
            store.upsertBatch(listOf(item, other))
            observer.onBatch(listOf(item, other))
            store.markTrashed(listOf(otherKey))
            assertOnlyPeoplePending(store, key)
            assertEquals(setOf(key, otherKey), store.presentKeys(MediaType.Image).toSet())

            testScanner(ScanMemoryLibrary(emptyList()), store, observer).scan()

            assertTrue(store.presentKeys(MediaType.Image).isEmpty())
            assertOnlyPeoplePending(store)
        }
    }

    @Test
    fun fileTrashedWhileItsPageWasInFlightStaysTrashed() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            val systemTrash = mutableSetOf<MediaKey>()
            val asked = mutableListOf<Set<MediaKey>>()
            val observer = observer(store, SystemTrash { keys -> asked += keys.toSet(); keys.filter { it in systemTrash }.toSet() })
            observer.onBatch(listOf(item, other))
            // The scanner read a page with both files. Before the page is handled,
            // the user trashes `item` and the system dialog returns OK.
            systemTrash += key
            store.markTrashed(listOf(key))

            observer.onBatch(listOf(item, other))

            // Only the Trashed row was checked, and the system still has it.
            assertEquals(listOf(setOf(key)), asked)
            assertOnlyPeoplePending(store, otherKey)
            assertEquals(setOf(key), store.trashedKeys(listOf(key, otherKey)))
        }
    }

    @Test
    fun systemTrashIsNotAskedWhenNoRowInThePageIsTrashed() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            var calls = 0
            val observer = observer(store, SystemTrash { calls++; emptySet() })
            observer.onBatch(listOf(item))
            observer.onBatch(listOf(item, other))

            assertEquals(0, calls)
            // Both rows can carry the same scan time, so compare as a set, not in list order.
            assertEquals(setOf(key, otherKey), store.observePending(MediaCategory.People).first().map { it.key }.toSet())
        }
    }

    @Test
    fun failedSystemTrashCheckRestoresAsBefore() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            val observer = observer(store, SystemTrash { throw IllegalStateException("provider gone") })
            observer.onBatch(listOf(item))
            store.markTrashed(listOf(key))

            observer.onBatch(listOf(item))

            assertOnlyPeoplePending(store, key)
        }
    }

    @Test
    fun securityExceptionFromSystemTrashCheckStopsThePage() = runBlocking {
        withInMemoryScanResultStoreForTest(RuntimeEnvironment.getApplication()) { store ->
            val observer = observer(store, SystemTrash { throw SecurityException("access removed") })
            observer.onBatch(listOf(item))
            store.markTrashed(listOf(key))

            assertThrows(SecurityException::class.java) { runBlocking { observer.onBatch(listOf(item, other)) } }

            assertEquals(setOf(key), store.trashedKeys(listOf(key)))
            assertOnlyPeoplePending(store)
        }
    }

    private fun observer(
        store: RoomScanResultStore,
        systemTrash: SystemTrash = SystemTrash.NONE,
    ) = DetectionBatchObserver(
        results = RoomAnalysisRecords(store),
        parallelism = 1,
        systemTrash = systemTrash,
    ) {
        peopleSignals().copy(
            nsfw = DetectionResult(emptyMap(), "nsfw-test", "v1"),
            labels = DetectionResult(emptyMap(), "labels-test", "v1"),
            anime = animeResult(0f),
        )
    }

    private suspend fun assertOnlyPeoplePending(store: RoomScanResultStore, vararg keys: MediaKey) {
        val counts = observeHomePendingCounts(store).first()
        for (tile in homeTiles) {
            val expected = if (tile == MediaCategory.People) keys.size else 0
            assertEquals(tile.name, expected, counts[tile])
        }
        for (category in ScanCategory.entries) {
            val expected = if (category == ScanCategory.People) keys.toList() else emptyList()
            assertEquals(category.name, expected, store.observePending(category).first().map { it.key })
        }
        for (category in MediaCategory.entries) {
            val expected = if (category == MediaCategory.People) keys.toList() else emptyList()
            assertEquals(category.name, expected, store.observePending(category).first().map { it.key })
        }
    }
}
