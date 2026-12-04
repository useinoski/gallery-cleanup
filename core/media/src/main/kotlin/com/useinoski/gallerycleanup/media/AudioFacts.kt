package com.useinoski.gallerycleanup.media

/**
 * Two MediaStore audio flags the scan does not keep on
 * [com.useinoski.gallerycleanup.model.MediaItem].
 *
 * [isMusic] is `IS_MUSIC`. [isRecording] is `IS_RECORDING`, which only
 * Android 12 and later have; on Android 11 it is always false.
 *
 * They are looked up when an audio file is classified, not stored in the
 * `media_item` table, so the rescan pass (which rebuilds items from Room)
 * reads the same flags as the walk.
 */
data class AudioFacts(
    val isMusic: Boolean,
    val isRecording: Boolean,
) {
    companion object {
        /** Neither flag. A file the store does not return gets this. */
        val NONE = AudioFacts(isMusic = false, isRecording = false)
    }
}

/**
 * Looks up [AudioFacts] for MediaStore audio ids.
 *
 * The result holds only ids the store returned. A missing id means the
 * store does not have that file (or this app cannot see it), and the caller
 * uses [AudioFacts.NONE]. A [SecurityException] means audio access was
 * revoked and must reach the caller unchanged.
 */
fun interface AudioFactsSource {
    suspend fun facts(ids: Collection<Long>): Map<Long, AudioFacts>

    companion object {
        /** Returns nothing, so every file is [AudioFacts.NONE]. For tests and builds with no audio. */
        val NONE = AudioFactsSource { emptyMap() }
    }
}
