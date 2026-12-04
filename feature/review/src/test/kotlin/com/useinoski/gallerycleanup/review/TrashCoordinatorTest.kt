package com.useinoski.gallerycleanup.review

import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request type is a String here, so no android.* class is needed.
 * [Harness.launchNext] plays the screen: take the published request, then acknowledge it.
 */
class TrashCoordinatorTest {
    @Test
    fun batchSizes() {
        assertEquals(emptyList<Int>(), batchSizes(0))
        assertEquals(listOf(1), batchSizes(1))
        assertEquals(listOf(2000), batchSizes(2000))
        assertEquals(listOf(2000, 1), batchSizes(2001))
        assertEquals(listOf(2000, 2000, 500), batchSizes(4500))
    }

    @Test
    fun zeroItemsRequestsNothingAndLaunchesNothing() {
        val h = Harness()
        h.start(emptyList())
        assertTrue(h.requests.isEmpty())
        assertNull(h.coordinator.launch.value)
        assertFalse(h.coordinator.active.value)
        assertEquals(0, h.allTrashed)
    }

    @Test
    fun okMarksOnlyThatBatchThenContinuesAndClearsAfterTheLast() = runTest {
        val h = Harness()
        h.start(items(2001))
        assertEquals("r0", h.launchNext())
        assertTrue(h.decisions.trashed.isEmpty())
        h.coordinator.onResult(true)
        assertEquals(listOf(2000), h.decisions.trashed.map { it.size })
        assertEquals(0, h.allTrashed)
        assertTrue(h.coordinator.active.value)
        assertEquals("r1", h.launchNext())
        h.coordinator.onResult(true)
        assertEquals(listOf(2000, 1), h.decisions.trashed.map { it.size })
        assertEquals(MediaKey(MediaType.Image, 2000), h.decisions.trashed[1].single())
        assertEquals(1, h.allTrashed)
        assertFalse(h.coordinator.active.value)
        assertNull(h.coordinator.launch.value)
    }

    @Test
    fun cancelMarksNothingMoreAndNeverRequestsALaterBatch() = runTest {
        val h = Harness()
        h.start(items(4500))
        h.launchNext()
        h.coordinator.onResult(true)
        h.launchNext()
        h.coordinator.onResult(false)
        assertEquals(listOf(2000), h.decisions.trashed.map { it.size })
        assertEquals(2, h.requests.size)
        assertNull(h.coordinator.launch.value)
        assertEquals(0, h.allTrashed)
        assertEquals(0, h.failed)
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun factoryExceptionFailsWithNothingMarked() = runTest {
        val h = Harness(failOnRequest = 0)
        h.start(items(3))
        assertEquals(1, h.failed)
        assertTrue(h.decisions.trashed.isEmpty())
        assertNull(h.coordinator.launch.value)
        assertEquals(0, h.allTrashed)
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun factoryExceptionOnLaterBatchKeepsEarlierBatchTrashedAndStops() = runTest {
        val h = Harness(failOnRequest = 1)
        h.start(items(2001))
        h.launchNext()
        h.coordinator.onResult(true)
        assertEquals(1, h.failed)
        assertEquals(listOf(2000), h.decisions.trashed.map { it.size })
        assertEquals(0, h.allTrashed)
    }

    @Test
    fun markTrashedExceptionFailsAndStops() = runTest {
        val h = Harness(markError = IllegalStateException("db"))
        h.start(items(2001))
        h.launchNext()
        h.coordinator.onResult(true)
        assertEquals(1, h.failed)
        assertEquals(1, h.requests.size)
        assertNull(h.coordinator.launch.value)
        assertEquals(0, h.allTrashed)
    }

    @Test
    fun acknowledgeClearsTheLaunchSoItIsNotLaunchedTwice() {
        val h = Harness()
        h.start(items(1))
        val launch = h.coordinator.launch.value!!
        h.coordinator.acknowledge(launch.id + 1) // wrong id: ignored
        assertEquals(launch, h.coordinator.launch.value)
        h.coordinator.acknowledge(launch.id)
        assertNull(h.coordinator.launch.value)
    }

    @Test
    fun startWhileActiveIsIgnored() {
        val h = Harness()
        h.start(items(1))
        h.start(items(5))
        assertEquals(1, h.requests.size)
    }

    @Test
    fun restoredProgressMarksTheCurrentBatchAndContinuesWithLookedUpUris() = runTest {
        val h = Harness(
            restored = TrashProgress(current = keys(0, 2), remaining = keys(2, 4)),
            maxBatch = 2,
            uriFor = { key -> if (key.id == 3L) null else "uri-${key.id}" },
        )
        h.coordinator.onResult(true)
        assertEquals(listOf(keys(0, 2)), h.decisions.trashed)
        assertEquals(listOf(listOf("uri-2")), h.requests) // key 3 left the list, skipped
        h.launchNext()
        h.coordinator.onResult(true)
        assertEquals(1, h.allTrashed)
    }

    @Test
    fun staleResultWithNothingInFlightIsIgnored() = runTest {
        val h = Harness()
        h.coordinator.onResult(true)
        assertTrue(h.decisions.trashed.isEmpty())
        assertEquals(0, h.allTrashed)
    }

    @Test
    fun missingMiddleUriIsSkippedAndNeverMarked() = runTest {
        val h = Harness(gone = mutableSetOf("uri-1"))
        h.start(items(3))
        assertEquals(listOf(listOf("uri-0", "uri-2")), h.requests)
        h.launchNext()
        h.coordinator.onResult(true)
        assertEquals(listOf(listOf(MediaKey(MediaType.Image, 0), MediaKey(MediaType.Image, 2))), h.decisions.trashed)
        assertEquals(0, h.failed)
        assertEquals(1, h.allTrashed)
    }

    @Test
    fun allGoneSkipsDialogMarksNothingButClearsSelection() {
        val h = Harness(gone = mutableSetOf("uri-0", "uri-1"))
        h.start(items(2))
        assertTrue(h.requests.isEmpty())
        assertNull(h.coordinator.launch.value)
        assertEquals(1, h.allTrashed)
        assertEquals(0, h.failed)
        assertTrue(h.decisions.trashed.isEmpty())
        assertFalse(h.coordinator.active.value)
    }

    @Test
    fun emptyStartNeverCallsOnAllTrashed() {
        val h = Harness()
        h.start(emptyList())
        assertEquals(0, h.allTrashed)
    }

    @Test
    fun illegalArgumentRetriesOnceWithoutTheStaleUri() = runTest {
        lateinit var h: Harness
        h = Harness(illegalOn = setOf(0), onIllegal = { h.gone += "uri-1" })
        h.start(items(3))
        assertEquals(listOf(listOf("uri-0", "uri-1", "uri-2"), listOf("uri-0", "uri-2")), h.requests)
        h.launchNext()
        h.coordinator.onResult(true)
        assertEquals(listOf(listOf(MediaKey(MediaType.Image, 0), MediaKey(MediaType.Image, 2))), h.decisions.trashed)
        assertEquals(0, h.failed)
    }

    @Test
    fun illegalArgumentTwiceFailsWithNothingMarked() = runTest {
        val h = Harness(illegalOn = setOf(0, 1))
        h.start(items(2))
        assertEquals(2, h.requests.size)
        assertEquals(1, h.failed)
        assertEquals(0, h.allTrashed)
        assertTrue(h.decisions.trashed.isEmpty())
        assertNull(h.coordinator.launch.value)
    }

    @Test
    fun illegalArgumentRetryLeavesOutUnreadableUrisBeforeTheCheck() = runTest {
        val h = Harness(illegalOn = setOf(0), readable = { uri -> uri != "uri-1" })
        h.start(items(3))
        assertEquals(listOf(listOf("uri-0", "uri-1", "uri-2"), listOf("uri-0", "uri-2")), h.existsCalls)
        assertEquals(listOf("uri-0", "uri-2"), h.requests.last())
        h.launchNext()
        h.coordinator.onResult(true)
        assertEquals(listOf(listOf(MediaKey(MediaType.Image, 0), MediaKey(MediaType.Image, 2))), h.decisions.trashed)
        assertEquals(0, h.failed)
    }

    @Test
    fun unreadableUrisAreKeptInTheFirstRequest() {
        val h = Harness(readable = { false })
        h.start(items(2))
        assertEquals(listOf(listOf("uri-0", "uri-1")), h.requests)
    }

    @Test
    fun restoredCurrentMakesChainActiveAndIgnoresStart() {
        val h = Harness(restored = TrashProgress(current = keys(1, 2), remaining = keys(2, 3)))
        assertTrue(h.coordinator.active.value)

        h.start(items(3))

        assertNull(h.coordinator.launch.value)
        assertTrue(h.requests.isEmpty())
    }

    @Test
    fun okWaitsForGridBeforeResolvingRemaining() = runTest {
        var gridReady = false
        var waited = false
        val h = Harness(
            restored = TrashProgress(current = keys(1, 2), remaining = keys(2, 3)),
            uriFor = { key -> if (gridReady) "uri-${key.id}" else null },
            awaitGrid = { waited = true; gridReady = true },
        )

        h.coordinator.onResult(true)

        assertTrue(waited)
        assertEquals(listOf(keys(1, 2)), h.decisions.trashed)
        assertEquals(listOf(listOf("uri-2")), h.requests)
        assertEquals(0, h.allTrashed)
    }

    @Test
    fun cancelDoesNotWaitForGrid() = runTest {
        var waited = false
        val h = Harness(
            restored = TrashProgress(current = keys(1, 2), remaining = keys(2, 3)),
            awaitGrid = { waited = true },
        )

        h.coordinator.onResult(false)

        assertFalse(waited)
        assertFalse(h.coordinator.active.value)
        assertEquals(0, h.allTrashed)
    }

    @Test
    fun existenceIsCheckedOncePerBatch() {
        val h = Harness()
        h.start(items(2001))
        assertEquals(listOf(2000), h.existsCalls.map { it.size })
        h.launchNext()
        h.result(true)
        assertEquals(listOf(2000, 1), h.existsCalls.map { it.size })
    }

    @Test
    fun illegalArgumentRetryChecksExistenceOneMoreTime() {
        val h = Harness(illegalOn = setOf(0))
        h.start(items(3))
        assertEquals(listOf(3, 3), h.existsCalls.map { it.size })
    }

    @Test
    fun allGoneNeverBuildsARequestAndChecksOnce() {
        val h = Harness(gone = mutableSetOf("uri-0", "uri-1"))
        h.start(items(2))
        assertEquals(1, h.existsCalls.size)
        assertTrue(h.requests.isEmpty())
    }

    private fun items(n: Int) = (0 until n).map { i -> TrashItem(MediaKey(MediaType.Image, i.toLong()), "uri-$i") }

    private fun keys(from: Int, to: Int) = (from until to).map { MediaKey(MediaType.Image, it.toLong()) }

    private fun batchSizes(n: Int): List<Int> {
        val h = Harness()
        h.start(items(n))
        val sizes = mutableListOf<Int>()
        while (h.coordinator.launch.value != null) {
            h.launchNext()
            sizes += h.requests.last().size
            h.result(true)
        }
        return sizes
    }

    private class Harness(
        failOnRequest: Int = -1,
        markError: Exception? = null,
        restored: TrashProgress? = null,
        maxBatch: Int = MAX_TRASH_BATCH,
        uriFor: (MediaKey) -> String? = { null },
        val gone: MutableSet<String> = mutableSetOf(),
        /** Throws IllegalArgumentException on these 0-based create() calls. */
        val illegalOn: Set<Int> = emptySet(),
        /** Runs when create() throws IllegalArgumentException, e.g. to make a URI vanish. */
        val onIllegal: () -> Unit = {},
        awaitGrid: suspend () -> Unit = {},
        readable: (String) -> Boolean = { true },
    ) {
        val requests = mutableListOf<List<String>>()
        val decisions = Decisions(markError)
        var allTrashed = 0
        var failed = 0
        val existsCalls = mutableListOf<List<String>>()

        val coordinator = TrashCoordinator(
            factory = TrashRequestFactory<String> { uris ->
                val index = requests.size
                requests += uris
                if (index in illegalOn) {
                    onIllegal()
                    throw IllegalArgumentException("stale")
                }
                if (index == failOnRequest) throw SecurityException("denied")
                "r$index"
            },
            decisions = decisions,
            onAllTrashed = { allTrashed++ },
            onFailed = { failed++ },
            restored = restored,
            uriFor = uriFor,
            maxBatch = maxBatch,
            exists = UriExists { uris ->
                existsCalls += uris
                uris.filter { uri -> uri !in gone }.toSet()
            },
            awaitGrid = awaitGrid,
            readable = readable,
        )

        fun start(items: List<TrashItem>) = runBlocking { coordinator.start(items) }

        fun result(ok: Boolean) = runBlocking { coordinator.onResult(ok) }

        /** What the composable does: read the request, then acknowledge it. */
        fun launchNext(): String {
            val launch = coordinator.launch.value!!
            coordinator.acknowledge(launch.id)
            return launch.request
        }
    }

    private class Decisions(private val markError: Exception?) : ReviewDecisions {
        val trashed = mutableListOf<List<MediaKey>>()
        override suspend fun markKept(keys: Collection<MediaKey>) = Unit
        override suspend fun markPending(keys: Collection<MediaKey>) = Unit
        override suspend fun markTrashed(keys: Collection<MediaKey>) {
            markError?.let { throw it }
            trashed += keys.toList()
        }
    }
}
