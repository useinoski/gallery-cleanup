package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.detection.anime.AnimeStyleDetector
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.model.ScanStore
import com.useinoski.gallerycleanup.prefs.AnimeScanStore

/**
 * Checks every photo once for anime after the anime model is added or changed.
 *
 * The anime score is not part of a row's `model_version`: a photo is stored
 * under whatever else matched (or Unflagged), and its Anime list entry is an
 * `item_category` row. So a photo scored before the anime check looks
 * current to [PendingRescan] and would never be checked. This does what
 * [NudityRescore] does for a strictness change: while the stored anime
 * model differs from [current], [rescanVersions] keeps only the audio rule
 * (and the retired video rule, if the caller still passes it), so every
 * pending photo and scanned video row counts as outdated once. Videos are
 * checked frame by frame, like for nudity.
 *
 * It is an intersection, so it composes with [NudityRescore] in either order
 * and keeps whatever rule set the caller passes in.
 *
 * [afterRescan] records [current] only after a pass reached
 * [ScanPhase.Completed]. A cancelled or failed pass leaves the old value, and
 * the next scan tries again.
 */
internal class AnimeRescan(
    private val store: AnimeScanStore,
    private val current: String = CURRENT,
) {
    private val needed: Boolean = store.scoredAnimeModel() != current

    fun rescanVersions(versions: Set<String>): Set<String> =
        if (needed) versions.intersect(RULE_VERSIONS) else versions

    suspend fun afterRescan(runs: ScanStore) {
        if (needed && runs.readRun().phase == ScanPhase.Completed) {
            store.markAnimeModelScored(current)
        }
    }

    companion object {
        /** The anime model plus [FlagPolicy.ANIME_RULES_VERSION]; either changing means one more look. */
        const val CURRENT: String = AnimeStyleDetector.MODEL_VERSION + "|rules" + FlagPolicy.ANIME_RULES_VERSION

        private val RULE_VERSIONS: Set<String> = setOf(FlagPolicy.VIDEO_RULE, FlagPolicy.AUDIO_RULE)
    }
}
