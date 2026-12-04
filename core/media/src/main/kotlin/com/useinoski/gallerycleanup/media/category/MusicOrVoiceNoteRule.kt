package com.useinoski.gallerycleanup.media.category

import com.useinoski.gallerycleanup.model.CategoryRule
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItemMetadata
import com.useinoski.gallerycleanup.model.MediaType

/**
 * Splits audio into [MediaCategory.Music] and [MediaCategory.OtherAudio].
 *
 * Every audio file gets exactly one of the two:
 *
 * - A voice note ([isVoiceNote]) is [MediaCategory.OtherAudio], even when
 *   MediaStore set IS_MUSIC on it. Some phones index a chat app's voice
 *   note folder and flag the files as music.
 * - Otherwise IS_MUSIC ([MediaItemMetadata.isMusic]) is
 *   [MediaCategory.Music].
 * - Everything else is [MediaCategory.OtherAudio]: ringtones, alarms,
 *   notification sounds, podcasts, and audio the store does not call music.
 *
 * Images and videos return an empty set. The rule reads only the metadata.
 * It does not open the file and does not listen to it.
 */
object MusicOrVoiceNoteRule : CategoryRule {
    override fun categorize(item: MediaItemMetadata): Set<MediaCategory> {
        if (item.type != MediaType.Audio) return emptySet()
        return if (item.isMusic && !isVoiceNote(item)) {
            setOf(MediaCategory.Music)
        } else {
            setOf(MediaCategory.OtherAudio)
        }
    }
}

/**
 * True when [item] looks like a voice note, a voice memo, or a call
 * recording. Any one of these is enough:
 *
 * 1. [MediaItemMetadata.isRecording] (`IS_RECORDING`, Android 12 and later).
 * 2. A folder in [MediaItemMetadata.relativePath] whose name contains
 *    "voice note" (`WhatsApp Voice Notes`, `WhatsApp Business Voice Notes`),
 *    or is one of [RECORDING_FOLDERS] (`Recordings/`, Samsung's
 *    `Recordings/Voice Recorder/` and `Recordings/Call/`). The match is on
 *    the whole folder name, ignoring case, so `Music/Live Recordings/` is
 *    not a voice note.
 * 3. A WhatsApp push-to-talk file name, such as `PTT-20261201-WA0003.opus`,
 *    or a name starting with "Call recording".
 * 4. A speech-only codec in [MediaItemMetadata.mimeType] (AMR or 3GPP
 *    audio), which voice recorders use and music does not.
 *
 * Only audio can be a voice note. An image or video returns false.
 */
fun isVoiceNote(item: MediaItemMetadata): Boolean {
    if (item.type != MediaType.Audio) return false
    if (item.isRecording) return true
    if (inVoiceFolder(item.relativePath)) return true
    val name = item.displayName?.trim().orEmpty()
    if (WHATSAPP_PTT.containsMatchIn(name)) return true
    if (name.startsWith(CALL_RECORDING_PREFIX, ignoreCase = true)) return true
    val mime = item.mimeType?.substringBefore(';')?.trim()?.lowercase()
    return mime != null && mime in SPEECH_MIME_TYPES
}

private fun inVoiceFolder(relativePath: String?): Boolean {
    if (relativePath.isNullOrBlank()) return false
    return relativePath.split('/').any { segment ->
        val folder = segment.trim().lowercase()
        folder.isNotEmpty() && (VOICE_NOTE_FOLDER in folder || folder in RECORDING_FOLDERS)
    }
}

private const val VOICE_NOTE_FOLDER = "voice note"
private const val CALL_RECORDING_PREFIX = "call recording"

/** Whole folder names, lower case. */
internal val RECORDING_FOLDERS: Set<String> = setOf(
    "recordings",
    "voice recorder",
    "voicerecorder",
    "voice recordings",
    "sound recorder",
    "call",
    "call recordings",
    "callrecordings",
    "call recorder",
)

/** AMR and 3GPP audio are speech codecs. Lower case, without parameters. */
internal val SPEECH_MIME_TYPES: Set<String> = setOf(
    "audio/amr",
    "audio/amr-wb",
    "audio/3gpp",
    "audio/3gpp2",
)

/** `PTT-20261201-WA0003.opus`: WhatsApp's name for a voice note. */
private val WHATSAPP_PTT = Regex("^PTT-\\d{8}-WA\\d+", RegexOption.IGNORE_CASE)
