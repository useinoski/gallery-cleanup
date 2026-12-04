package com.useinoski.gallerycleanup.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFactsQueryTest {
    @Test
    fun idsAreSortedDeduplicatedAndInlined() {
        assertEquals(
            listOf("_id IN (2,5,9)"),
            audioFactsSelections(listOf(9L, 2L, 5L, 2L, -1L)),
        )
    }

    @Test
    fun noUsableIdsMeansNoQuery() {
        assertTrue(audioFactsSelections(emptyList()).isEmpty())
        assertTrue(audioFactsSelections(listOf(-4L)).isEmpty())
    }

    @Test
    fun largeBatchesAreSplitIntoChunks() {
        val ids = (1L..(AUDIO_FACTS_CHUNK * 2L + 1L)).toList()
        val selections = audioFactsSelections(ids)
        assertEquals(3, selections.size)
        assertTrue(selections[0].startsWith("_id IN (1,2,"))
        assertEquals("_id IN (${AUDIO_FACTS_CHUNK * 2 + 1})", selections[2])
    }

    @Test
    fun isRecordingIsOnlyAskedForOnAndroid12AndLater() {
        assertArrayEquals(arrayOf("_id", "is_music"), audioFactsColumns(30))
        assertArrayEquals(arrayOf("_id", "is_music", "is_recording"), audioFactsColumns(31))
        assertArrayEquals(arrayOf("_id", "is_music", "is_recording"), audioFactsColumns(36))
    }
}
