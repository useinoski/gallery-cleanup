package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemTrashQueryTest {
    @Test
    fun selectionUsesOnePlaceholderPerIdAndBindsIdsAsStrings() {
        val (where, args) = trashedSelection(listOf(3L, 5L, 8L))
        assertEquals("_id IN (?,?,?)", where)
        assertEquals(listOf("3", "5", "8"), args.toList())
    }

    @Test
    fun queriesEachTypeSeparatelyInChunksAndMapsIdsBackToKeys() = runBlocking {
        val calls = mutableListOf<Pair<MediaType, List<Long>>>()
        val keys = (1L..5L).map { MediaKey(MediaType.Image, it) } + MediaKey(MediaType.Video, 1)
        val found = trashedByChunks(keys, chunkSize = 2) { type, ids ->
            calls += type to ids
            if (type == MediaType.Image) ids.filter { it % 2 == 1L }.toSet() else ids.toSet()
        }
        assertEquals(
            listOf(
                MediaType.Image to listOf(1L, 2L),
                MediaType.Image to listOf(3L, 4L),
                MediaType.Image to listOf(5L),
                MediaType.Video to listOf(1L),
            ),
            calls,
        )
        assertEquals(
            setOf(
                MediaKey(MediaType.Image, 1),
                MediaKey(MediaType.Image, 3),
                MediaKey(MediaType.Image, 5),
                MediaKey(MediaType.Video, 1),
            ),
            found,
        )
    }

    @Test
    fun noKeysMeansNoQuery() = runBlocking {
        var calls = 0
        assertTrue(trashedByChunks(emptyList()) { _, _ -> calls++; emptySet() }.isEmpty())
        assertEquals(0, calls)
    }

    @Test
    fun defaultChunkStaysUnderTheBindLimit() {
        assertTrue(SYSTEM_TRASH_ID_CHUNK <= 900)
    }
}
