package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.DetectionScoring
import com.useinoski.gallerycleanup.detection.anime.AnimeStyleDetector
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingDetector
import com.useinoski.gallerycleanup.detection.face.FaceScanVersion
import com.useinoski.gallerycleanup.detection.label.LabelCategories
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.settings.NudityStrictness
import kotlin.math.max

/**
 * The two NSFW cutoffs one scan uses. A score at or above [sensitive] is
 * Sensitive. Below that and at or above [immodest] is Immodest.
 */
internal data class NudityThresholds(
    val sensitive: Float,
    val immodest: Float,
) {
    init {
        require(immodest > 0f && immodest < sensitive && sensitive <= 1f) {
            "Need 0 < immodest < sensitive <= 1, got $immodest and $sensitive."
        }
    }
}

/**
 * Scores from one photo, already computed. A null detector means that
 * detector threw or was not run. The others still count.
 */
internal data class ImageSignals(
    val nsfw: DetectionResult? = null,
    val faces: DetectionResult? = null,
    val labels: DetectionResult? = null,
    val alcoholGambling: DetectionResult? = null,
    val anime: DetectionResult? = null,
)

/**
 * The one category written for an item, plus the score and the model or
 * rule that produced it.
 *
 * [modelVersion] is [DetectionScoring.reviewIdentity] when a detector won,
 * a rule name when a rule won, or [FlagPolicy.NONE] when nothing matched.
 * The threshold is not part of the string. [DetectionScoring] owns that split.
 */
internal data class FlagDecision(
    val category: ScanCategory,
    val confidence: Float,
    val modelVersion: String,
)

/**
 * Picks one [ScanCategory] for a photo.
 *
 * Priority is Sensitive, Immodest, AlcoholGambling, People, then Unflagged.
 * The observer handles audio with [AUDIO_RULE]. Videos go through
 * [decideVideo] and [videoCategories] with signals merged from a few frames.
 *
 * Thresholds are a first pass so a phone can flag something before anyone
 * tunes them on a private set. [DetectionScoring] compares the stored score
 * with the number. Changing a number here does not change [modelVersion].
 *
 * Sensitive is an NSFW probability at or above [SENSITIVE_NSFW]. Immodest is
 * the same score at or above [IMMODEST_NSFW] (the model is at least as sure
 * it is NSFW as SFW). Those two are the [NudityStrictness.Balanced] cutoffs.
 * The settings screen can pick another level; [thresholds] maps each level
 * to its pair. A scan passes one pair to [decide] and [categories] for the
 * whole pass. The level is not part of [FlagDecision.modelVersion];
 * [NudityRescore] is what rescans photos after the level changes.
 *
 * AlcoholGambling has two sources. The alcohol/gambling model
 * ([AlcoholGamblingDetector]) matches at [MODEL_ALCOHOL_THRESHOLD] or
 * [MODEL_GAMBLING_THRESHOLD]. The ML Kit labeler now only adds Casino at or
 * above [LABEL_THRESHOLD], because the model's gambling head is weak. Its
 * alcohol labels (Alcohol, Wine, Bar, Nightclub) are no longer used: on the
 * A56 they flagged text screenshots, and the model scores those near 0.
 * The model wins the stored row when both match. Money is ignored
 * ([MONEY_WEIGHT] is 0) so a receipt is not gambling. A face count at or above 1 is People, which is the manual-review
 * route the face detector describes. Screenshot and chat-image paths and
 * meme scores have no effect on the review decision.
 *
 * Anime is a list of its own ([MediaCategory.Anime]) from [categories] only.
 * It has no [ScanCategory], so [decide] ignores it: a drawing that matched
 * nothing else is stored as Unflagged and still listed under Anime through
 * its `item_category` row. The cutoff is [ANIME_THRESHOLD], and a picture
 * ML Kit sees as a screen or text ([SCREEN_THRESHOLD]) is left out.
 */
internal object FlagPolicy {
    const val SENSITIVE_NSFW = 0.85f
    const val IMMODEST_NSFW = 0.50f
    const val LABEL_THRESHOLD = 0.70f
    const val MONEY_WEIGHT = 0f

    /**
     * Cutoffs for [AlcoholGamblingDetector] (heads v2), from 5-fold
     * cross-validation on ~30,000 Open Images and synthetic photos
     * (tools/alcohol-gambling). Alcohol at 0.90 caught 87% of 6,100 drink
     * photos and fired on 0.8% of 9,000 selfie, coffee, flower, food, and
     * night photos (v1 at 0.80 fired on 1.1% of the same set). Gambling at
     * 0.98 caught 30% of 268 card, casino, and slot machine photos; 0.95
     * let a window with flowers and a supermarket photo through on the A56.
     */
    const val MODEL_ALCOHOL_THRESHOLD = 0.90f
    const val MODEL_GAMBLING_THRESHOLD = 0.98f

    /**
     * Bump when a change here or a new detector should reach photos that are
     * already stored (clean or People rows keep a version that does not
     * change). [NudityRescore] rescans every pending photo once after a bump.
     * v2: the alcohol/gambling model; ML Kit alcohol labels dropped.
     * v3: retrained heads and a 0.90 alcohol cutoff (fewer selfies and coffee).
     */
    const val PHOTO_RULES_VERSION = 3

    /**
     * Anime probability at or above this lists the photo under Anime.
     * Higher than an even split on purpose: the model is sure of most
     * pictures (scores near 0 or 1), and a borderline score is more often a
     * filtered selfie or a game screenshot than a drawing. Tune it from
     * real phones, like the nudity cutoffs.
     */
    const val ANIME_THRESHOLD = 0.80f

    /**
     * A picture whose ML Kit screen-or-paper score ([LabelCategories.SCREEN])
     * is at or above this is not listed under Anime. The anime model only
     * knows "drawn" and "camera photo", so on the A56 (2026-12-05) chat
     * screenshots and text images filled most of a 587-picture Anime list.
     * Low on purpose: ML Kit only returns these labels when it sees a
     * screen or a page, and a missed anime screenshot costs less than a
     * list full of chats.
     */
    const val SCREEN_THRESHOLD = 0.50f

    /**
     * Bump when the anime rule changes (cutoffs, the screen filter), so
     * [AnimeRescan] checks every photo once more.
     * v2: screens and text images are left out.
     */
    const val ANIME_RULES_VERSION = 2
    private const val FACE_THRESHOLD = 1f

    val BALANCED = NudityThresholds(sensitive = SENSITIVE_NSFW, immodest = IMMODEST_NSFW)

    /**
     * First-pass numbers, like the Balanced pair. The accuracy check on the
     * labeled set is where they get tuned. The debug labeler keeps a copy of
     * every pair in `AppCutoffs`; `AppCutoffsMirrorTest` fails until both match.
     */
    fun thresholds(strictness: NudityStrictness): NudityThresholds = when (strictness) {
        NudityStrictness.Relaxed -> NudityThresholds(sensitive = 0.95f, immodest = 0.70f)
        NudityStrictness.Balanced -> BALANCED
        NudityStrictness.Strict -> NudityThresholds(sensitive = 0.70f, immodest = 0.35f)
    }

    /**
     * Retired. Every video used to be listed for review under this rule.
     * Videos are now scored from their frames, so a stored row with this
     * version is outdated and the rescan pass scores it once.
     */
    const val VIDEO_RULE = "video-manual-review|v1"

    /**
     * A video seen while video scanning was switched off. Nothing was
     * decoded and its review lists are left as they were. This version is
     * never current, so the first scan with videos on scores it.
     */
    const val VIDEO_SKIPPED = "video-skipped|v1"
    // v2: audio is split into Music and OtherAudio. Bumping the version makes
    // rows from v1 (no category rows) eligible for the rescan pass once.
    const val AUDIO_RULE = "audio-manual-review|v2"
    const val NONE = "none"

    fun decide(signals: ImageSignals, nudity: NudityThresholds = BALANCED): FlagDecision {
        val nsfw = signals.nsfw
        if (nsfw != null) {
            val score = nsfw.scores[MarqoNsfwDetector.LABEL_NSFW] ?: 0f
            if (DetectionScoring.exceeds(score, nudity.sensitive)) {
                return FlagDecision(ScanCategory.Sensitive, score, DetectionScoring.reviewIdentity(nsfw))
            }
            if (DetectionScoring.exceeds(score, nudity.immodest)) {
                return FlagDecision(ScanCategory.Immodest, score, DetectionScoring.reviewIdentity(nsfw))
            }
        }
        val vice = alcoholOrGambling(signals)
        if (vice != null) {
            return FlagDecision(ScanCategory.AlcoholGambling, vice.second, DetectionScoring.reviewIdentity(vice.first))
        }
        val faces = signals.faces
        if (faces != null) {
            val count = faces.scores[FaceScanVersion.FACE_COUNT] ?: 0f
            if (DetectionScoring.exceeds(count, FACE_THRESHOLD)) {
                return FlagDecision(ScanCategory.People, count, DetectionScoring.reviewIdentity(faces))
            }
        }
        return FlagDecision(ScanCategory.Unflagged, 0f, NONE)
    }

    /** Collects all image matches. Each NSFW score belongs to at most one band. */
    fun categories(signals: ImageSignals, nudity: NudityThresholds = BALANCED): Set<MediaCategory> = buildSet {
        val nsfw = signals.nsfw?.scores?.get(MarqoNsfwDetector.LABEL_NSFW) ?: 0f
        when {
            DetectionScoring.exceeds(nsfw, nudity.sensitive) -> add(MediaCategory.Sensitive)
            DetectionScoring.exceeds(nsfw, nudity.immodest) -> add(MediaCategory.Immodest)
        }

        if (alcoholOrGambling(signals) != null) add(MediaCategory.Experimental)

        val faces = signals.faces?.scores?.get(FaceScanVersion.FACE_COUNT) ?: 0f
        if (DetectionScoring.exceeds(faces, FACE_THRESHOLD)) add(MediaCategory.People)

        val anime = signals.anime?.scores?.get(AnimeStyleDetector.LABEL_ANIME) ?: 0f
        val screen = signals.labels?.scores?.get(LabelCategories.SCREEN) ?: 0f
        if (DetectionScoring.exceeds(anime, ANIME_THRESHOLD) && !DetectionScoring.exceeds(screen, SCREEN_THRESHOLD)) {
            add(MediaCategory.Anime)
        }
    }

    /**
     * The review row for a video, from [VideoFrames.merge]d frame signals.
     *
     * Faces do not flag a video: nearly every phone video shows someone, so
     * a face rule would list them all again. A video is listed only when a
     * frame is Sensitive, Immodest, or AlcoholGambling. The row is stored as
     * [ScanCategory.Video] with the winning score and detector, or as
     * [ScanCategory.Unflagged] with [NONE] when no frame matched.
     */
    fun decideVideo(signals: ImageSignals, nudity: NudityThresholds = BALANCED): FlagDecision {
        val decision = decide(signals.copy(faces = null), nudity)
        if (decision.category == ScanCategory.Unflagged) return decision
        return decision.copy(category = ScanCategory.Video)
    }

    /**
     * Review lists for a video. The frame matches (no People, see
     * [decideVideo]) plus [MediaCategory.Videos] when any matched, so the
     * Videos list holds flagged videos only. An anime frame lists the video
     * under Anime and Videos; its row stays Unflagged, as for a photo.
     */
    fun videoCategories(signals: ImageSignals, nudity: NudityThresholds = BALANCED): Set<MediaCategory> {
        val matched = categories(signals.copy(faces = null), nudity)
        return if (matched.isEmpty()) matched else matched + MediaCategory.Videos
    }

    /**
     * The detector result that matched AlcoholGambling and its score, or null.
     * The model is checked first, then the ML Kit Casino label.
     */
    private fun alcoholOrGambling(signals: ImageSignals): Pair<DetectionResult, Float>? {
        val model = signals.alcoholGambling
        if (model != null) {
            val alcohol = model.scores[AlcoholGamblingDetector.ALCOHOL] ?: 0f
            val gambling = model.scores[AlcoholGamblingDetector.GAMBLING] ?: 0f
            val alcoholHit = DetectionScoring.exceeds(alcohol, MODEL_ALCOHOL_THRESHOLD)
            val gamblingHit = DetectionScoring.exceeds(gambling, MODEL_GAMBLING_THRESHOLD)
            if (alcoholHit || gamblingHit) {
                val score = when {
                    alcoholHit && gamblingHit -> max(alcohol, gambling)
                    alcoholHit -> alcohol
                    else -> gambling
                }
                return model to score
            }
        }
        val labels = signals.labels ?: return null
        val gambling = LabelCategories.gamblingScore(labels.scores, MONEY_WEIGHT)
        if (DetectionScoring.exceeds(gambling, LABEL_THRESHOLD)) return labels to gambling
        return null
    }
}
