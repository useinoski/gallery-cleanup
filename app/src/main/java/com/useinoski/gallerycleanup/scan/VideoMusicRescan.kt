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
 * is a pass of its own: [records] only returns video keys, and
 * [CURRENT_VERSIONS] holds just the audio rule, so every scored or failed
 * video row counts as outdated once. Kept and trashed rows are left alone,
 * as for any rescan.
 *
 * Audio files do not need this: [FlagPolicy.AUDIO_RULE] went up, so the
 * normal rescan already hears them.
 *
 * [afterRescan] records [current] only after the pass reached
 * [ScanPhase.Completed] with videos switched on. With the Home "Scan videos"
 * switch off no video is decoded, so nothing is recorded and the first pass
 * with videos on does the work.
 */
internal class VideoMusicRescan(
    private val store: MusicScanStore,
    private val scanVideos: Boolean,
    private val current: String = CURRENT,
) {
    val needed: Boolean = scanVideos && store.scoredMusicModel() != current

    /** [base] with [AnalysisRecords.keysNeedingRescan] narrowed to videos. */
    fun records(base: AnalysisRecords): AnalysisRecords = object : AnalysisRecords by base {
        override suspend fun keysNeedingRescan(currentModelVersions: Collection<String>): List<MediaKey> =
            videoKeys(base.keysNeedingRescan(currentModelVersions))
    }

    suspend fun afterRescan(runs: ScanStore) {
        if (needed && runs.readRun().phase == ScanPhase.Completed) {
            store.markMusicModelScored(current)
        }
    }

    companion object {
        /** The music model plus [FlagPolicy.MUSIC_RULES_VERSION]; either changing means one more listen. */
        const val CURRENT: String = MusicDetector.MODEL_VERSION + "|rules" + FlagPolicy.MUSIC_RULES_VERSION

        /** Only the audio rule is current, so every video row is outdated (audio keys are filtered out). */
        val CURRENT_VERSIONS: Set<String> = setOf(FlagPolicy.AUDIO_RULE)

        fun videoKeys(keys: List<MediaKey>): List<MediaKey> = keys.filter { key -> key.type == MediaType.Video }
    }
}
