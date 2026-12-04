package com.useinoski.gallerycleanup.review

import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The path for a stale URI the existence check cannot judge, with the real
 * [batchedUriExists] and [isMediaStoreUri]. The parser cannot read the odd
 * URI, so the first check counts it present and it goes into the first
 * request. If `createTrashRequest` then throws IllegalArgumentException, the
 * retry leaves out the unreadable URI, re-checks `existing()` once, and
 * rebuilds the request from what is left.
 */
class TrashStaleUriRetryTest {
    private val good = "content://media/external/images/media/1"
    private val gone = "content://media/external/images/media/2"
    private val odd = "content://media/external/downloads/media/9" // not images|video|audio

    @Test
    fun parserRejectsUrisOutsideTheThreeCollections() {
        assertNull(parseMediaUri(odd))
        assertNull(parseMediaUri("content://media/external/images/media/"))
        assertNull(parseMediaUri("content://media/external/images/media/1/extra"))
        assertNull(parseMediaUri("content://media/internal/images/media/1"))
        assertFalse(isMediaStoreUri(odd))
        assertTrue(isMediaStoreUri(good))
    }

    @Test
    fun unreadableUriGoesInFirstRequestThenIaeRetryDropsItAndTheVanishedFile() = runBlocking {
        val h = Harness(failOn = setOf(0), onFail = { h -> h.provider = setOf(1L) })
        h.coordinator.start(h.items)
        // First check: odd counts as present (unparseable), so all three go to the first request.
        assertEquals(listOf(good, gone, odd), h.requests[0])
        // Retry: odd is left out before the check; the check runs once more and drops image 2.
        // h.checks records what each check was asked, not what it answered.
        assertEquals(listOf(listOf(good, gone, odd), listOf(good, gone)), h.checks)
        assertEquals(listOf(good), h.requests[1])
        h.coordinator.onResult(true)
        assertEquals(listOf(listOf(h.items[0].key)), h.trashed)
        assertEquals(0, h.failed)
        assertEquals(1, h.allTrashed)
    }

    @Test
    fun iaeAgainAfterTheRetryFailsWithNothingMarked() = runBlocking {
        val h = Harness(failOn = setOf(0, 1))
        h.coordinator.start(h.items)
        assertEquals(listOf(listOf(good, gone, odd), listOf(good, gone)), h.requests)
        assertEquals(1, h.failed)
        assertEquals(0, h.allTrashed)
        assertTrue(h.trashed.isEmpty())
        assertNull(h.coordinator.launch.value)
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun onlyUnreadableUrisLeftAfterIaeSkipsTheBatchWithoutAnError() = runBlocking {
        val h = Harness(failOn = setOf(0), onFail = { h -> h.provider = emptySet() })
        h.coordinator.start(h.items)
        assertEquals(1, h.requests.size)
        assertEquals(0, h.failed)
        assertEquals(1, h.allTrashed)
        assertTrue(h.trashed.isEmpty())
        assertNull(h.coordinator.launch.value)
    }

    private inner class Harness(
        /** 0-based create() calls that throw IllegalArgumentException. */
        private val failOn: Set<Int>,
        private val onFail: (Harness) -> Unit = {},
    ) {
        var provider = setOf(1L, 2L) // ids the "provider" still has
        val checks = mutableListOf<List<String>>()
        val requests = mutableListOf<List<String>>()
        val trashed = mutableListOf<List<MediaKey>>()
        var failed = 0
        var allTrashed = 0
        val items = listOf(good, gone, odd).mapIndexed { i, uri ->
            TrashItem(MediaKey(MediaType.Image, i.toLong()), uri)
        }
        private val existing = batchedUriExists(Dispatchers.Unconfined) { _, ids ->
            ids.filter { it in provider }.toSet()
        }

        val coordinator = TrashCoordinator(
            factory = TrashRequestFactory<String> { uris ->
                val index = requests.size
                requests += uris
                if (index in failOn) {
                    onFail(this)
                    throw IllegalArgumentException("stale")
                }
                "r$index"
            },
            decisions = object : ReviewDecisions {
                override suspend fun markKept(keys: Collection<MediaKey>) = Unit
                override suspend fun markPending(keys: Collection<MediaKey>) = Unit
                override suspend fun markTrashed(keys: Collection<MediaKey>) {
                    trashed += keys.toList()
                }
            },
            onAllTrashed = { allTrashed++ },
            onFailed = { failed++ },
            exists = UriExists { uris -> checks += uris; existing.existing(uris) },
            readable = ::isMediaStoreUri,
        )
    }
}
