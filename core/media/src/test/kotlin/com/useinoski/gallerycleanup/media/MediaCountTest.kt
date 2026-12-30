package com.useinoski.gallerycleanup.media

import com.useinoski.gallerycleanup.media.category.toRuleMetadata
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCountTest {
    @Test
    fun skipsCollectionsTheCallerCannotRead() {
        val seen = mutableListOf<StoreQuery>()
        val counts = assembleCounts(
            ReadableMedia(images = true, videos = false, audio = false),
            fetch = { query ->
                seen += query
                4
            },
            fetchAudio = { error("audio is not readable") },
        )
        assertEquals(MediaCounts(images = 4, videos = null, music = null, otherAudio = null), counts)
        assertEquals(listOf(MediaType.Image), seen.map { it.type })
    }

    @Test
    fun audioCountsFollowTheListsAndFileAWhatsAppVoiceNoteAsOther() {
        val seen = mutableListOf<StoreQuery>()
        val counts = assembleCounts(
            ReadableMedia(images = false, videos = false, audio = true),
            fetch = { error("photos and videos are not readable") },
            fetchAudio = { query ->
                seen += query
                listOf(
                    audio("Music/song.mp3", isMusic = true),
                    // MediaStore flags WhatsApp voice notes as music.
                    audio("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202653/PTT-20261230-WA0001.opus", isMusic = true),
                    audio("Recordings/Voice 001.m4a", isMusic = false, isRecording = true),
                    audio("Ringtones/ring.ogg", isMusic = false),
                )
            },
        )
        assertEquals(1, counts.music)
        assertEquals(3, counts.otherAudio)
        assertEquals(4, counts.audio)
        assertEquals(listOf(StoreQuery(MediaType.Audio, NOT_PENDING)), seen)
    }

    @Test
    fun pageQueryAsksForOneExtraRowAndSortsNewestFirst() {
        val query = pageQuery(MediaPageRequest(MediaType.Video, offset = 20, limit = 10))
        assertEquals(MediaType.Video, query.type)
        assertEquals(20, query.offset)
        assertEquals(11, query.limit)
        assertEquals(NOT_PENDING, query.selection)
        assertTrue(query.sortOrder!!.contains(COL_DATE_ADDED))
        assertTrue(query.sortOrder.contains(COL_ID))
    }

    @Test
    fun pageOfDropsTheExtraRowAndAdvancesTheOffset() {
        val rows = List(11) { index -> sample(index.toLong()) }
        val page = pageOf(rows, offset = 20, limit = 10)
        assertEquals(10, page.items.size)
        assertEquals(30, page.nextOffset)
        assertEquals(0, page.items.first().id)
    }

    @Test
    fun lastPageHasNoNextOffset() {
        val page = pageOf(listOf(sample(1)), offset = 0, limit = 10)
        assertEquals(1, page.items.size)
        assertNull(page.nextOffset)
    }

    @Test
    fun relativePathJoinsFolderAndDisplayName() {
        assertEquals(
            "DCIM/Camera/IMG_0001.jpg",
            relativeItemPath("DCIM/Camera/", "IMG_0001.jpg"),
        )
        assertEquals("IMG_0001.jpg", relativeItemPath(null, "IMG_0001.jpg"))
        assertNull(relativeItemPath("  ", " "))
    }

    private fun audio(path: String, isMusic: Boolean, isRecording: Boolean = false) = MediaItem(
        id = 1,
        uri = "content://media/external/audio/media/1",
        type = MediaType.Audio,
        dateAdded = 0,
        size = 1,
        path = path,
        mimeType = null,
    ).toRuleMetadata(AudioFacts(isMusic = isMusic, isRecording = isRecording))

    private fun sample(id: Long) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        type = MediaType.Image,
        dateAdded = 0,
        size = 1,
        path = null,
        mimeType = "image/jpeg",
    )
}
