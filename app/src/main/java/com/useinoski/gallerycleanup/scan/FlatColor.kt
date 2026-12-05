package com.useinoski.gallerycleanup.scan

/**
 * How much of a picture is one flat colour. Text images and screenshots are
 * mostly background (white, black, a chat colour); drawings and photos are not.
 * Colours are grouped 16 levels per channel, so JPEG noise on a plain
 * background still counts as one colour.
 */
internal object FlatColor {
    private const val SHIFT = 4
    private const val LEVELS = 256 shr SHIFT

    /** Share (0..1) of [pixels] (Android ARGB ints) in the most common colour group. */
    fun share(pixels: IntArray): Float {
        if (pixels.isEmpty()) return 0f
        val counts = IntArray(LEVELS * LEVELS * LEVELS)
        var best = 0
        for (pixel in pixels) {
            val r = (pixel shr (16 + SHIFT)) and (LEVELS - 1)
            val g = (pixel shr (8 + SHIFT)) and (LEVELS - 1)
            val b = (pixel shr SHIFT) and (LEVELS - 1)
            val key = (r * LEVELS + g) * LEVELS + b
            val count = ++counts[key]
            if (count > best) best = count
        }
        return best.toFloat() / pixels.size
    }
}
