package com.useinoski.gallerycleanup.review

import kotlinx.coroutines.runBlocking
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Documents the path for a stale URI the existence check cannot judge: the
 * parser skips it, so it counts as present and stays in the batch; if
 * `createTrashRequest` then throws IllegalArgumentException, the coordinator
 * re-checks `existing()` once and rebuilds the request without it.
 */
class TrashStaleUriRetryTest {
    private val good = "content://media/external/images/media/1"
    private val gone = "content://media/external/images/media/2"
    private val odd = "content://media/external/downloads/media/9" // not images|video|audio

    @Test
    fun parserSkipsUrisOutsideTheThreeCollections() {
        assertNull(parseMediaUri(odd))
        assertNull(parseMediaUri("content://media/external/images/media/"))
        assertNull(parseMediaUri("content://media/external/images/media/1/extra"))
        assertNull(parseMediaUri("content://media/internal/images/media/1"))
    }

    @Test
    fun unparseableUriStaysInBatchThenIaeRetryDropsIt() = runBlocking {
        var provider = setOf(1L, 2L) // ids the "provider" still has
        val checks = mutableListOf<List<String>>()
        val existing = batchedUriExists(kotlinx.coroutines.Dispatchers.Unconfined) { _, ids ->
            ids.filter { it in provider }.toSet()
        }
        val requests = mutableListOf<List<String>>()
        val trashed = mutableListOf<List<MediaKey>>()
        var failed = 0
        val coordinator = TrashCoordinator(
            factory = TrashRequestFactory<String> { uris ->
                requests += uris
                if (requests.size == 1) {
                    // The system rejects the odd URI; meanwhile image 2 vanished.
                    provider = setOf(1L)
                    throw IllegalArgumentException("stale")
                }
                "r"
            },
            decisions = object : ReviewDecisions {
                override suspend fun markKept(keys: Collection<MediaKey>) = Unit
                override suspend fun markPending(keys: Collection<MediaKey>) = Unit
                override suspend fun markTrashed(keys: Collection<MediaKey>) {
                    trashed += keys.toList()
                }
            },
            onAllTrashed = {},
            onFailed = { failed++ },
            restored = null,
            uriFor = { null },
            maxBatch = MAX_TRASH_BATCH,
            exists = UriExists { uris -> existing.existing(uris).also { checks += uris } },
            awaitGrid = {},
        )
        val items = listOf(good, gone, odd).mapIndexed { i, u ->
            TrashItem(MediaKey(MediaType.Image, i.toLong()), u)
        }
        coordinator.start(items)
        // First check: odd is "present" (unparseable), so all three go to the first request.
        assertEquals(listOf(good, gone, odd), requests[0])
        // Retry: re-checked once; the vanished image is dropped, odd stays.
        assertEquals(2, checks.size)
        assertEquals(listOf(good, odd), requests[1])
        coordinator.onResult(true)
        assertEquals(listOf(listOf(items[0].key, items[2].key)), trashed)
        assertEquals(0, failed)
    }
}
