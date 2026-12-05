package com.useinoski.gallerycleanup.scan

import org.junit.Assert.assertEquals
import org.junit.Test

class FlatColorTest {
    @Test
    fun countsTheMostCommonColourGroup() {
        val black = 0xFF000000.toInt()
        val nearBlack = 0xFF0A0C0E.toInt() // same 16-level group as black
        val white = 0xFFFFFFFF.toInt()
        val red = 0xFFFF0000.toInt()
        val pixels = intArrayOf(black, nearBlack, black, white, red, white, black, nearBlack)
        assertEquals(5f / 8f, FlatColor.share(pixels), 0f)
    }

    @Test
    fun emptyAndAllDifferent() {
        assertEquals(0f, FlatColor.share(IntArray(0)), 0f)
        val all = IntArray(4096) { (0xFF shl 24) or ((it shr 8) shl 20) or (((it shr 4) and 15) shl 12) or ((it and 15) shl 4) }
        assertEquals(1f / 4096f, FlatColor.share(all), 0f)
    }
}
