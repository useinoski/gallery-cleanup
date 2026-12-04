package com.useinoski.gallerycleanup.locked

/** Largest power of two that keeps the long side at or above [maxEdge]. */
internal fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
    val longSide = maxOf(width, height)
    val target = maxEdge.coerceAtLeast(1)
    var sample = 1
    while (longSide / (sample * 2) >= target) sample *= 2
    return sample
}
