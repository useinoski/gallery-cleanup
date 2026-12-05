package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.DetectionScoring
import com.useinoski.gallerycleanup.detection.anime.AnimeStyleDetector
import com.useinoski.gallerycleanup.detection.face.FaceScanVersion
import com.useinoski.gallerycleanup.detection.label.LabelCategories
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.detection.text.TextAmount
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
    val anime: DetectionResult? = null,
    /** Only measured when [anime] passed [FlagPolicy.ANIME_THRESHOLD]; null otherwise or on failure. */
    val text: DetectionResult? = null,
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
 * [NudityRescore] is what rescans photos after the level changes. Alcohol or Casino at or above [LABEL_THRESHOLD] is
 * AlcoholGambling. Money is ignored ([MONEY_WEIGHT] is 0) so a receipt is not
 * gambling. A face count at or above 1 is People, which is the manual-review
 * route the face detector describes. Screenshot and chat-image paths and
 * meme scores have no effect on the review decision.
 *
 * Anime is a list of its own ([MediaCategory.Anime]) from [categories] only.
 * It has no [ScanCategory], so [decide] ignores it: a drawing that matched
 * nothing else is stored as Unflagged and still listed under Anime through
 * its `item_category` row. See [isAnime] for the cutoffs and the filters
 * that keep screenshots, text images, and edited photos of people out.
 */
internal object FlagPolicy {
    const val SENSITIVE_NSFW = 0.85f
    const val IMMODEST_NSFW = 0.50f
    const val LABEL_THRESHOLD = 0.70f
    const val MONEY_WEIGHT = 0f

    /**
     * Anime probability at or above this lists the photo under Anime.
     * Higher than an even split on purpose: the model is sure of most
     * pictures (scores near 0 or 1), and a borderline score is more often a
     * filtered selfie or a game screenshot than a drawing. Tune it from
     * real phones, like the nudity cutoffs.
     */
    const val ANIME_THRESHOLD = 0.95f

    /**
     * When the face detector finds a real face, the anime score must reach
     * this instead. ML Kit's face model is trained on real faces and rarely
     * fires on drawings, so a face plus an anime score is usually a filtered
     * or edited photo of a person (seen on the A56, 2026-12-05).
     */
    const val ANIME_WITH_FACE_THRESHOLD = 0.99f

    /**
     * Text covering this share of the picture or more keeps it out of Anime.
     * A chat screenshot or a quote image is mostly text; a drawing with a
     * caption or a speech bubble is not.
     */
    const val TEXT_AREA_LIMIT = 0.10f

    /** This many letters and digits or more also keeps a picture out of Anime. */
    const val TEXT_CHARS_LIMIT = 60f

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
     * v3: cutoff 0.95, 0.99 with a real face, text measured by ML Kit OCR.
     */
    const val ANIME_RULES_VERSION = 3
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
        val labels = signals.labels
        if (labels != null) {
            val alcohol = labels.scores[LabelCategories.ALCOHOL] ?: 0f
            val gambling = LabelCategories.gamblingScore(labels.scores, MONEY_WEIGHT)
            if (matchesAlcoholOrGambling(alcohol, gambling)) {
                return FlagDecision(
                    ScanCategory.AlcoholGambling,
                    max(alcohol, gambling),
                    DetectionScoring.reviewIdentity(labels),
                )
            }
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

        val labels = signals.labels
        if (labels != null) {
            val alcohol = labels.scores[LabelCategories.ALCOHOL] ?: 0f
            val gambling = LabelCategories.gamblingScore(labels.scores, MONEY_WEIGHT)
            if (matchesAlcoholOrGambling(alcohol, gambling)) add(MediaCategory.Experimental)
        }

        val faces = signals.faces?.scores?.get(FaceScanVersion.FACE_COUNT) ?: 0f
        if (DetectionScoring.exceeds(faces, FACE_THRESHOLD)) add(MediaCategory.People)

        if (isAnime(signals)) add(MediaCategory.Anime)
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

    /** True when the classifier should run the text check: the anime score alone qualifies. */
    fun needsTextCheck(anime: DetectionResult?): Boolean =
        DetectionScoring.exceeds(anime?.scores?.get(AnimeStyleDetector.LABEL_ANIME) ?: 0f, ANIME_THRESHOLD)

    /**
     * Anime when the anime score reaches [ANIME_THRESHOLD] ([ANIME_WITH_FACE_THRESHOLD]
     * if a real face was found), ML Kit does not see a screen or a page
     * ([SCREEN_THRESHOLD]), and the text check found less than
     * [TEXT_AREA_LIMIT] of text and fewer than [TEXT_CHARS_LIMIT] letters.
     * A missing text result (not run, or failed) does not block Anime.
     */
    fun isAnime(signals: ImageSignals): Boolean {
        val anime = signals.anime?.scores?.get(AnimeStyleDetector.LABEL_ANIME) ?: return false
        val faces = signals.faces?.scores?.get(FaceScanVersion.FACE_COUNT) ?: 0f
        val cutoff = if (DetectionScoring.exceeds(faces, FACE_THRESHOLD)) ANIME_WITH_FACE_THRESHOLD else ANIME_THRESHOLD
        if (!DetectionScoring.exceeds(anime, cutoff)) return false
        val screen = signals.labels?.scores?.get(LabelCategories.SCREEN) ?: 0f
        if (DetectionScoring.exceeds(screen, SCREEN_THRESHOLD)) return false
        val text = signals.text?.scores ?: return true
        val area = text[TextAmount.TEXT_AREA] ?: 0f
        val chars = text[TextAmount.TEXT_CHARS] ?: 0f
        return !DetectionScoring.exceeds(area, TEXT_AREA_LIMIT) && !DetectionScoring.exceeds(chars, TEXT_CHARS_LIMIT)
    }

    private fun matchesAlcoholOrGambling(alcohol: Float, gambling: Float): Boolean =
        DetectionScoring.exceeds(alcohol, LABEL_THRESHOLD) ||
            DetectionScoring.exceeds(gambling, LABEL_THRESHOLD)
}
