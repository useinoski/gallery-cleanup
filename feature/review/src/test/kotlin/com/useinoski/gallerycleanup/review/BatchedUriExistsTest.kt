package com.useinoski.gallerycleanup.review

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class BatchedUriExistsTest {
    private class Query(val collection: MediaCollection, val ids: List<Long>)

    private fun image(id: Int) = "content://media/external/images/media/$id"
    private fun video(id: Int) = "content://media/external/video/media/$id"

    private fun run(
        uris: List<String>,
        dispatcher: CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
        queries: MutableList<Query> = mutableListOf(),
        answer: (MediaCollection, List<Long>) -> Set<Long>? = { _, ids -> ids.toSet() },
    ): Set<String> = runBlocking {
        batchedUriExists(dispatcher) { c, ids ->
            queries += Query(c, ids)
            answer(c, ids)
        }.existing(uris)
    }

    @Test
    fun parsesKnownFormsAndRejectsOthers() {
        assertEquals(ParsedMediaUri(MediaCollection.Images, 5), parseMediaUri(image(5)))
        assertEquals(ParsedMediaUri(MediaCollection.Video, 7), parseMediaUri(video(7)))
        assertEquals(ParsedMediaUri(MediaCollection.Audio, 9), parseMediaUri("content://media/external/audio/media/9"))
        assertNull(parseMediaUri("content://other/1"))
        assertNull(parseMediaUri("content://media/external/images/media/x"))
    }

    @Test
    fun selectionUsesOnePlaceholderPerIdAndBindsIdsAsStrings() {
        val (where, args) = idInSelection("_id", listOf(3L, 5L, 8L))
        assertEquals("_id IN (?,?,?)", where)
        assertEquals(listOf("3", "5", "8"), args.toList())
    }

    @Test
    fun onlyPresentItemsComeBackForTheTrashDialog() {
        val selected = listOf(image(1), image(2), image(3), video(4), video(5))
        val found = run(selected) { c, _ ->
            if (c == MediaCollection.Images) setOf(1L, 3L) else setOf(5L)
        }
        assertEquals(setOf(image(1), image(3), video(5)), found)
    }

    @Test
    fun allMissingGivesEmptySet() {
        assertEquals(emptySet<String>(), run(listOf(image(1), video(2))) { _, _ -> emptySet() })
    }

    @Test
    fun failureInOneCollectionKeepsItsUrisButNotOthersMissing() {
        val found = run(listOf(image(1), video(2))) { c, _ ->
            if (c == MediaCollection.Images) throw IllegalStateException("boom") else emptySet()
        }
        assertEquals(setOf(image(1)), found)
    }

    @Test
    fun chunksStayUnder900() {
        for ((n, expected) in listOf(1 to listOf(1), 900 to listOf(900), 901 to listOf(900, 1), 1800 to listOf(900, 900))) {
            val queries = mutableListOf<Query>()
            val found = run((1..n).map(::image), queries = queries)
            assertEquals("n=$n", expected, queries.map { it.ids.size })
            assertEquals(n, found.size)
        }
    }

    @Test
    fun mixOfCollectionsQueriesEachSeparately() {
        val queries = mutableListOf<Query>()
        run((1..901).map(::image) + (1..3).map(::video), queries = queries)
        assertEquals(listOf(900, 1), queries.filter { it.collection == MediaCollection.Images }.map { it.ids.size })
        assertEquals(listOf(3), queries.filter { it.collection == MediaCollection.Video }.map { it.ids.size })
        assertTrue(queries.all { it.ids.size <= MAX_IN_LIST })
    }

    @Test
    fun missingIdsAreLeftOutAndOriginalStringsReturned() {
        val found = run(listOf(image(1), image(2), video(2))) { c, ids ->
            if (c == MediaCollection.Images) setOf(1L) else ids.toSet()
        }
        assertEquals(setOf(image(1), video(2)), found)
    }

    @Test
    fun thrownQueryTreatsThatChunkAsPresent() {
        val uris = (1..901).map(::image)
        var call = 0
        val found = run(uris) { _, ids -> if (call++ == 0) throw IllegalStateException("boom") else emptySet<Long>().also { assertEquals(1, ids.size) } }
        assertEquals(uris.take(900).toSet(), found) // chunk 1 failed -> present; chunk 2 answered "none"
    }

    @Test
    fun nullCursorTreatsUrisAsPresent() {
        val uris = listOf(image(1), video(2))
        assertEquals(uris.toSet(), run(uris) { _, _ -> null })
    }

    @Test
    fun unparseableUriIsPresentAndNeverQueried() {
        val queries = mutableListOf<Query>()
        val found = run(listOf("weird://x", image(1)), queries = queries) { _, _ -> emptySet() }
        assertEquals(setOf("weird://x"), found)
        assertEquals(1, queries.size)
    }

    @Test
    fun queriesRunOnTheInjectedDispatcherNotTheCaller() {
        val callerThread = Thread.currentThread()
        val seen = mutableListOf<Thread>()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "fake-io") }
        val dispatcher = executor.asCoroutineDispatcherForTest()
        try {
            runBlocking {
                batchedUriExists(dispatcher) { _, ids -> seen += Thread.currentThread(); ids.toSet() }
                    .existing(listOf(image(1), video(1)))
            }
        } finally {
            executor.shutdown()
        }
        assertEquals(2, seen.size)
        assertTrue(seen.all { it.name.startsWith("fake-io") })
        assertNotEquals(callerThread, seen.first())
    }

    @Test
    fun recordingDispatcherSeesTheDispatch() = runTest {
        var dispatches = 0
        val inner = StandardTestDispatcher(testScheduler)
        val recording = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                dispatches++
                inner.dispatch(context, block)
            }
        }
        val found = batchedUriExists(recording) { _, ids -> ids.toSet() }.existing(listOf(image(1)))
        assertEquals(setOf(image(1)), found)
        assertTrue(dispatches > 0)
    }
}

private fun java.util.concurrent.ExecutorService.asCoroutineDispatcherForTest(): CoroutineDispatcher =
    this.asCoroutineDispatcher()
