package com.useinoski.gallerycleanup.media.category

import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItemMetadata
import com.useinoski.gallerycleanup.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicOrVoiceNoteRuleTest {
    private val music = setOf(MediaCategory.Music)
    private val other = setOf(MediaCategory.OtherAudio)

    @Test
    fun aSongFlaggedAsMusicIsMusic() {
        assertEquals(music, MusicOrVoiceNoteRule.categorize(audio("Music/Album/", "01 Intro.mp3", isMusic = true)))
        assertEquals(music, MusicOrVoiceNoteRule.categorize(audio("Download/", "song.flac", "audio/flac", isMusic = true)))
    }

    @Test
    fun audioWithoutTheMusicFlagIsOtherAudio() {
        assertEquals(other, MusicOrVoiceNoteRule.categorize(audio("Ringtones/", "Bell.ogg", "audio/ogg")))
        assertEquals(other, MusicOrVoiceNoteRule.categorize(audio("Notifications/", "Ping.ogg", "audio/ogg")))
        assertEquals(other, MusicOrVoiceNoteRule.categorize(audio("Music/", "song.mp3")))
    }

    @Test
    fun voiceNotesAreOtherAudioEvenWhenFlaggedAsMusic() {
        val voiceNotes = listOf(
            audio(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202648/",
                "PTT-20261126-WA0001.opus",
                "audio/ogg",
                isMusic = true,
            ),
            audio(
                "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Voice Notes/202648/",
                "PTT-20261126-WA0002.opus",
                "audio/ogg",
                isMusic = true,
            ),
            // The file was moved out of the voice notes folder; the name still says PTT.
            audio("Download/", "PTT-20261126-WA0003.opus", "audio/ogg", isMusic = true),
            audio("Recordings/Voice Recorder/", "Voice 001.m4a", "audio/mp4", isMusic = true),
            audio("Recordings/Call/", "Call recording Ali_261126_101500.m4a", "audio/mp4", isMusic = true),
            audio("Recordings/", "Memo.m4a", "audio/mp4", isMusic = true),
            audio("Music/", "Call recording 0123.m4a", "audio/mp4", isMusic = true),
            audio("Music/", "memo.amr", "audio/amr", isMusic = true),
            audio("Music/", "memo.3gp", "audio/3gpp", isMusic = true),
            audio("Music/", "memo.awb", "AUDIO/AMR-WB; rate=16000", isMusic = true),
            audio("Music/", "anything.m4a", "audio/mp4", isMusic = true, isRecording = true),
        )
        voiceNotes.forEach { item ->
            assertTrue("${item.relativePath}${item.displayName}", isVoiceNote(item))
            assertEquals("${item.relativePath}${item.displayName}", other, MusicOrVoiceNoteRule.categorize(item))
        }
    }

    @Test
    fun folderNamesMatchWholeFoldersOnly() {
        val notVoice = listOf(
            audio("Music/Live Recordings/", "Concert.mp3", isMusic = true),
            audio("Music/Calling/", "Track.mp3", isMusic = true),
            audio("Music/Call Me Maybe/", "Track.mp3", isMusic = true),
            audio("Music/", "PTTx.mp3", isMusic = true),
            audio("Music/", "My PTT-20261126-WA0001.mp3", isMusic = true),
        )
        notVoice.forEach { item ->
            assertFalse("${item.relativePath}${item.displayName}", isVoiceNote(item))
            assertEquals("${item.relativePath}${item.displayName}", music, MusicOrVoiceNoteRule.categorize(item))
        }
    }

    @Test
    fun folderAndCodecMatchesIgnoreCase() {
        assertTrue(isVoiceNote(audio("RECORDINGS/", "a.m4a", isMusic = true)))
        assertTrue(isVoiceNote(audio("Media/whatsapp VOICE NOTES/", "a.opus", isMusic = true)))
        assertTrue(isVoiceNote(audio("Music/", "ptt-20261126-wa0001.opus", isMusic = true)))
    }

    @Test
    fun missingPathNameAndTypeFallBackToTheMusicFlag() {
        assertEquals(music, MusicOrVoiceNoteRule.categorize(audio(null, null, null, isMusic = true)))
        assertEquals(other, MusicOrVoiceNoteRule.categorize(audio(null, null, null, isMusic = false)))
        assertEquals(music, MusicOrVoiceNoteRule.categorize(audio("", "", "", isMusic = true)))
    }

    @Test
    fun everyAudioFileGetsExactlyOneOfTheTwo() {
        listOf(true, false).forEach { isMusic ->
            listOf(true, false).forEach { isRecording ->
                val matches = MusicOrVoiceNoteRule.categorize(
                    audio("Music/", "a.mp3", isMusic = isMusic, isRecording = isRecording),
                )
                assertEquals(1, matches.size)
                assertTrue(matches.single() in setOf(MediaCategory.Music, MediaCategory.OtherAudio))
            }
        }
    }

    @Test
    fun imagesAndVideosAreNotAudioCategories() {
        val photo = imageAt(folder = "Recordings/", name = "PTT-20261126-WA0001.jpg")
        val video = imageAt(folder = "WhatsApp Voice Notes/", name = "clip.mp4", type = MediaType.Video)
            .copy(isMusic = true, isRecording = true)
        assertEquals(emptySet<MediaCategory>(), MusicOrVoiceNoteRule.categorize(photo))
        assertEquals(emptySet<MediaCategory>(), MusicOrVoiceNoteRule.categorize(video))
        assertFalse(isVoiceNote(photo))
        assertFalse(isVoiceNote(video))
    }

    private fun audio(
        folder: String?,
        name: String?,
        mime: String? = "audio/mpeg",
        isMusic: Boolean = false,
        isRecording: Boolean = false,
    ): MediaItemMetadata = imageAt(folder = folder, name = name, type = MediaType.Audio).copy(
        mimeType = mime,
        isMusic = isMusic,
        isRecording = isRecording,
    )
}
