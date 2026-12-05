package com.useinoski.gallerycleanup.detection.text

/**
 * How much readable text a picture holds. Pure math, so JVM tests can run it.
 *
 * [TEXT_AREA] is the share of the picture covered by text blocks (0..1).
 * [TEXT_CHARS] is the number of letters and digits read, capped at
 * [MAX_CHARS] so the score stays small. Neither is a probability.
 */
object TextAmount {
    const val ID = "mlkit-text-amount"
    const val ARTIFACT = "16.0.1"
    const val TEXT_AREA = "text_area"
    const val TEXT_CHARS = "text_chars"
    const val MAX_CHARS = 1_000
    const val DEFAULT_MAX_LONG_SIDE_PX = 1280

    fun version(maxLongSidePx: Int): String =
        "mlkit-text-recognition-latin-$ARTIFACT-bundled-amount-v1-long$maxLongSidePx"

    /** One text block's box, in pixels of the picture ML Kit saw. */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * Sums the block areas, clipped to the picture, and caps the total at 1.
     * Blocks rarely overlap, so a sum is close enough and cheap.
     */
    fun areaShare(boxes: List<Box>, width: Int, height: Int): Float {
        require(width > 0 && height > 0) { "picture size must be positive" }
        var area = 0L
        for (box in boxes) {
            val w = (minOf(box.right, width) - maxOf(box.left, 0)).coerceAtLeast(0)
            val h = (minOf(box.bottom, height) - maxOf(box.top, 0)).coerceAtLeast(0)
            area += w.toLong() * h.toLong()
        }
        return (area.toDouble() / (width.toLong() * height.toLong())).toFloat().coerceIn(0f, 1f)
    }

    fun letterCount(text: String): Int = text.count { it.isLetterOrDigit() }.coerceAtMost(MAX_CHARS)

    fun scores(boxes: List<Box>, text: String, width: Int, height: Int): Map<String, Float> = mapOf(
        TEXT_AREA to areaShare(boxes, width, height),
        TEXT_CHARS to letterCount(text).toFloat(),
    )
}
