package com.useinoski.gallerycleanup.media.category

import com.useinoski.gallerycleanup.media.AudioFacts
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaItemMetadata

/**
 * Copies the scan fields used by category rules.
 *
 * The old-item rule falls back to [MediaItem.dateAdded] until the scan query
 * carries `DATE_TAKEN`.
 *
 * [MediaItem] has no IS_MUSIC or IS_RECORDING flag, so the scanner looks
 * them up for audio and passes them as [audio]. Without it both flags are
 * false, which files audio as OtherAudio.
 */
fun MediaItem.toRuleMetadata(audio: AudioFacts = AudioFacts.NONE): MediaItemMetadata {
    val nameStart = (path?.lastIndexOf('/') ?: -1) + 1
    return MediaItemMetadata(
        type = type,
        relativePath = if (nameStart > 0) path?.substring(0, nameStart) else null,
        displayName = path?.substring(nameStart),
        mimeType = mimeType,
        dateTakenMillis = null,
        dateAdded = dateAdded,
        dateModified = null,
        durationMillis = null,
        isMusic = audio.isMusic,
        size = size,
        isRecording = audio.isRecording,
    )
}
