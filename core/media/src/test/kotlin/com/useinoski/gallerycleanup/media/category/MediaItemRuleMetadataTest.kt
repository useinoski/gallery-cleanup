package com.useinoski.gallerycleanup.media.category

import com.useinoski.gallerycleanup.media.AudioFacts
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaItemMetadata
import com.useinoski.gallerycleanup.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaItemRuleMetadataTest {
    private val item = MediaItem(
        id = 1,
        uri = "content://media/external/images/media/1",
        type = MediaType.Image,
        dateAdded = 1_700_000_000,
        size = 2_048,
        path = "DCIM/Camera/IMG_1.jpg",
        mimeType = "image/jpeg",
    )

    @Test
    fun splitsAtTheLastSlashAndCopiesAvailableFields() {
        assertEquals(
            MediaItemMetadata(
                type = MediaType.Image,
                relativePath = "DCIM/Camera/",
                displayName = "IMG_1.jpg",
                mimeType = "image/jpeg",
                dateTakenMillis = null,
                dateAdded = 1_700_000_000,
                dateModified = null,
                durationMillis = null,
                isMusic = false,
                size = 2_048,
            ),
            item.toRuleMetadata(),
        )
    }

    @Test
    fun audioFlagsComeFromTheLookupNotTheItem() {
        val song = item.copy(type = MediaType.Audio, path = "Music/song.mp3", mimeType = "audio/mpeg")
        val plain = song.toRuleMetadata()
        assertFalse(plain.isMusic)
        assertFalse(plain.isRecording)
        val flagged = song.toRuleMetadata(AudioFacts(isMusic = true, isRecording = true))
        assertTrue(flagged.isMusic)
        assertTrue(flagged.isRecording)
        assertEquals("Music/", flagged.relativePath)
        assertEquals("song.mp3", flagged.displayName)
    }

    @Test
    fun aBareFileNameHasNoRelativePath() {
        val metadata = item.copy(path = "IMG_1.jpg").toRuleMetadata()
        assertNull(metadata.relativePath)
        assertEquals("IMG_1.jpg", metadata.displayName)
    }

    @Test
    fun aMissingPathHasNoFolderOrFileName() {
        val metadata = item.copy(path = null).toRuleMetadata()
        assertNull(metadata.relativePath)
        assertNull(metadata.displayName)
    }
}
