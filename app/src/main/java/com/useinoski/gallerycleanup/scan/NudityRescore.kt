package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.model.ScanStore
import com.useinoski.gallerycleanup.settings.NudityStrictness
import com.useinoski.gallerycleanup.settings.ReviewSettingsStore

/**
 * Rescores photos once after the nudity strictness changes, or after
 * [FlagPolicy.PHOTO_RULES_VERSION] goes up (a new detector or rule, such as
 * the alcohol/gambling model, that clean and People rows would otherwise
 * never see).
 *
 * Only the winning score is stored on a row, so a photo filed under People
 * or left clean has no NSFW score to compare with a new cutoff. The photo
 * has to be classified again. Create one of these when a pass opens: it
 * reads the setting once, and the whole pass uses [strictness].
 *
 * When the setting differs from the one the stored rows were scored with,
 * [rescanVersions] keeps only the audio rule. Every photo and video row's
 * version then counts as outdated, so [PendingRescan] classifies every
 * pending photo and video again with the new cutoffs. Kept and trashed rows are left
 * alone, as they are for any rescan.
 *
 * [afterRescan] records the new level only once the pass reached
 * [ScanPhase.Completed]. A cancelled, failed, or revoked pass leaves the old
 * level recorded, so the next scan rescans again. Rows that pass already
 * rescored are classified a second time, with the same result.
 *
 * A change made while a scan runs is not lost: that pass recorded the level
 * it used, which differs from the new one, so the next scan rescans.
 *
 * With no stored rows there is nothing to rescore. Call
 * [recordCurrentLevels] first then, or the first scan would classify every
 * photo and video in the walk and once more after it.
 */
internal class NudityRescore(private val settings: ReviewSettingsStore) {
    val strictness: NudityStrictness = settings.nudityStrictness()

    val thresholds: NudityThresholds = FlagPolicy.thresholds(strictness)

    private val rulesChanged: Boolean = settings.scoredPhotoRulesVersion() != FlagPolicy.PHOTO_RULES_VERSION

    private val needed: Boolean = strictness != settings.scoredNudityStrictness() || rulesChanged

    fun rescanVersions(current: Set<String>): Set<String> =
        if (needed) setOf(FlagPolicy.AUDIO_RULE) else current

    suspend fun afterRescan(runs: ScanStore) {
        if (needed && runs.readRun().phase == ScanPhase.Completed) {
            settings.markNudityStrictnessScored(strictness)
            if (rulesChanged) settings.markPhotoRulesScored(FlagPolicy.PHOTO_RULES_VERSION)
        }
    }

    companion object {
        /**
         * Before a pass that starts with no stored rows. Every row it writes
         * uses the current strictness and rules. If the scan is stopped and
         * the strictness changes before it goes on, the recorded level no
         * longer matches, and the rows stored so far are rescored.
         */
        fun recordCurrentLevels(settings: ReviewSettingsStore) {
            settings.markNudityStrictnessScored(settings.nudityStrictness())
            settings.markPhotoRulesScored(FlagPolicy.PHOTO_RULES_VERSION)
        }
    }
}
