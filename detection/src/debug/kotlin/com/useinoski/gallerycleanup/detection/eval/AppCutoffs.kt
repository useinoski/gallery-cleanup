package com.useinoski.gallerycleanup.detection.eval

/**
 * Copies of the numbers the app's scan uses, so the labeler scores and judges
 * a photo the way a scan does. The scan's stricter rule for pages,
 * screenshots, and drawings (`FlagPolicy.isPageOrDrawing`) is not copied:
 * the labeler judges the NSFW score alone, so it can show more false alarms
 * than a scan, never fewer.
 *
 * `:detection` cannot see `:app`, so these are copies. `AppCutoffsMirrorTest`
 * in `:app` fails when they drift from `FlagPolicy.thresholds` or
 * `BitmapDecode.MAX_LONG_SIDE_PX`. Change the app first, then these.
 *
 * Public only so that test can read it. It is still debug-only.
 */
object AppCutoffs {
    /** Long side the scan decodes to before the NSFW model sees the photo. */
    const val SCAN_LONG_SIDE_PX = 640

    /** One pair per `NudityStrictness` level, keyed by its stored id. */
    val levels: List<LevelCutoffs> = listOf(
        LevelCutoffs(level = "relaxed", sensitive = 0.93f, immodest = 0.85f),
        LevelCutoffs(level = "balanced", sensitive = 0.90f, immodest = 0.75f),
        LevelCutoffs(level = "strict", sensitive = 0.80f, immodest = 0.50f),
    )
}

/**
 * A score at or above [sensitive] goes to the Nudity list. Below that and at
 * or above [immodest] goes to Suggestive. Floats, like the app, so a score
 * exactly on a cutoff is judged the same way here and in a scan.
 */
data class LevelCutoffs(
    val level: String,
    val sensitive: Float,
    val immodest: Float,
)
