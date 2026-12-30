package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.detection.music.MusicDetector
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.model.ScanStore
import com.useinoski.gallerycleanup.prefs.MusicScanStore

/**
 * Listens to every video once after the music check is added or changed.
 *
 * A video scored before the music check looks current to [PendingRescan]:
 * its row keeps the frame result (or [FlagPolicy.NONE]), which is still a
 * current version. Unlike [AnimeRescan], this must not touch photos (a photo
 * has no sound, and rescanning the whole library would take hours), so it
 * cannot shrink the version set the way [AnimeRescan] does. [records] adds
 * the video keys to the ones the normal rescan already returns. It is one
 * list for one pass, so a video that is also due for another reason is
 * scored once. Kept and trashed rows are left alone, as for any rescan.
 *
 * Audio files do not need this: [FlagPolicy.AUDIO_RULE] went up, so the
 * normal rescan already hears them.
 *
 * [walkCoversLibrary] is [FullRescan.active]: the walk has just heard every
 * video, so nothing is added, and the pass still counts as the one listen.
 *
 * [afterRescan] records [current] only after the pass reached
 * [ScanPhase.Completed] with videos switched on. With the Home "Scan videos"
 * switch off no video is decoded, so nothing is recorded and the first pass
 * with videos on does the work.
 */
internal class VideoMusicRescan(
    private val store: MusicScanStore,
    scanVideos: Boolean,
    private val walkCoversLibrary: Boolean = false,
    private val current: String = CURRENT,
) {
    val needed: Boolean = scanVideos && store.scoredMusicModel() != current

    /** [base], with every video added to [AnalysisRecords.keysNeedingRescan] while [needed]. */
    fun records(base: AnalysisRecords): AnalysisRecords {
        if (!needed || walkCoversLibrary) return base
        return object : AnalysisRecords by base {
            override suspend fun keysNeedingRescan(currentModelVersions: Collection<String>): List<MediaKey> {
                val due = base.keysNeedingRescan(currentModelVersions)
                val videos = base.keysNeedingRescan(NO_VIDEO_VERSIONS).filter { key -> key.type == MediaType.Video }
                return (due + videos).distinct()
            }
        }
    }

    suspend fun afterRescan(runs: ScanStore) {
        if (needed && runs.readRun().phase == ScanPhase.Completed) {
            store.markMusicModelScored(current)
        }
    }

    companion object {
        /** The music model plus [FlagPolicy.MUSIC_RULES_VERSION]; either changing means one more listen. */
        const val CURRENT: String = MusicDetector.MODEL_VERSION + "|rules" + FlagPolicy.MUSIC_RULES_VERSION

        /** No video row stores the audio rule, so with only this current every video is outdated. */
        private val NO_VIDEO_VERSIONS: Set<String> = setOf(FlagPolicy.AUDIO_RULE)
    }
}
