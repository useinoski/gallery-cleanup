package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.DetectionScoring
import com.useinoski.gallerycleanup.detection.face.FaceScanVersion
import com.useinoski.gallerycleanup.detection.label.LabelCategories
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.model.MediaCategory
import kotlin.math.max

/**
 * Scores from one photo, already computed. A null detector means that
 * detector threw or was not run. The others still count.
 */
internal data class ImageSignals(
    val nsfw: DetectionResult? = null,
    val faces: DetectionResult? = null,
    val labels: DetectionResult? = null,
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
 * The observer handles videos and audio with [VIDEO_RULE] and [AUDIO_RULE].
 *
 * Thresholds are a first pass so a phone can flag something before anyone
 * tunes them on a private set. [DetectionScoring] compares the stored score
 * with the number. Changing a number here does not change [modelVersion].
 *
 * Sensitive is an NSFW probability at or above [SENSITIVE_NSFW]. Immodest is
 * the same score at or above [IMMODEST_NSFW] (the model is at least as sure
 * it is NSFW as SFW). Alcohol or Casino at or above [LABEL_THRESHOLD] is
 * AlcoholGambling. Money is ignored ([MONEY_WEIGHT] is 0) so a receipt is not
 * gambling. A face count at or above 1 is People, which is the manual-review
 * route the face detector describes. Screenshot and chat-image paths and
 * meme scores have no effect on the review decision.
 */
internal object FlagPolicy {
    const val SENSITIVE_NSFW = 0.85f
    const val IMMODEST_NSFW = 0.50f
    const val LABEL_THRESHOLD = 0.70f
    const val MONEY_WEIGHT = 0f
    private const val FACE_THRESHOLD = 1f

    const val VIDEO_RULE = "video-manual-review|v1"
    // v2: audio is split into Music and OtherAudio. Bumping the version makes
    // rows from v1 (no category rows) eligible for the rescan pass once.
    const val AUDIO_RULE = "audio-manual-review|v2"
    const val NONE = "none"

    fun decide(signals: ImageSignals): FlagDecision {
        val nsfw = signals.nsfw
        if (nsfw != null) {
            val score = nsfw.scores[MarqoNsfwDetector.LABEL_NSFW] ?: 0f
            if (DetectionScoring.exceeds(score, SENSITIVE_NSFW)) {
                return FlagDecision(ScanCategory.Sensitive, score, DetectionScoring.reviewIdentity(nsfw))
            }
            if (DetectionScoring.exceeds(score, IMMODEST_NSFW)) {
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
    fun categories(signals: ImageSignals): Set<MediaCategory> = buildSet {
        val nsfw = signals.nsfw?.scores?.get(MarqoNsfwDetector.LABEL_NSFW) ?: 0f
        when {
            DetectionScoring.exceeds(nsfw, SENSITIVE_NSFW) -> add(MediaCategory.Sensitive)
            DetectionScoring.exceeds(nsfw, IMMODEST_NSFW) -> add(MediaCategory.Immodest)
        }

        val labels = signals.labels
        if (labels != null) {
            val alcohol = labels.scores[LabelCategories.ALCOHOL] ?: 0f
            val gambling = LabelCategories.gamblingScore(labels.scores, MONEY_WEIGHT)
            if (matchesAlcoholOrGambling(alcohol, gambling)) add(MediaCategory.Experimental)
        }

        val faces = signals.faces?.scores?.get(FaceScanVersion.FACE_COUNT) ?: 0f
        if (DetectionScoring.exceeds(faces, FACE_THRESHOLD)) add(MediaCategory.People)
    }

    private fun matchesAlcoholOrGambling(alcohol: Float, gambling: Float): Boolean =
        DetectionScoring.exceeds(alcohol, LABEL_THRESHOLD) ||
            DetectionScoring.exceeds(gambling, LABEL_THRESHOLD)
}
