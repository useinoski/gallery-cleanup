package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.anime.AnimeMath
import com.useinoski.gallerycleanup.detection.anime.AnimeStyleDetector
import com.useinoski.gallerycleanup.detection.anime.AnimeVersions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AnimeMathTest {
    @Test
    fun labelsAreAnimeThenReal() {
        assertEquals(listOf("anime", "real"), AnimeMath.labels)
        assertEquals(AnimeMath.LABEL_ANIME, AnimeStyleDetector.LABEL_ANIME)
        assertEquals(AnimeVersions.MODEL_VERSION, AnimeStyleDetector.MODEL_VERSION)
    }

    @Test
    fun normalizationMapsToMinusOneThroughOne() {
        assertEquals(-1f, AnimeMath.normalize(0), 1e-6f)
        assertEquals(1f, AnimeMath.normalize(255), 1e-6f)
        assertEquals(0.00392f, AnimeMath.normalize(128), 1e-4f)
    }

    @Test
    fun transparentPixelsAreLaidOnWhite() {
        assertEquals(10, AnimeMath.overWhite(10, 255))
        assertEquals(255, AnimeMath.overWhite(0, 0))
        assertEquals(128, AnimeMath.overWhite(0, 127))
    }

    @Test
    fun writesPlanarRgb() {
        val plane = AnimeMath.INPUT_SIZE * AnimeMath.INPUT_SIZE
        val pixels = IntArray(plane) { 0xFF000000.toInt() }
        pixels[0] = 0xFFFF8000.toInt() // opaque orange
        pixels[1] = 0x00000000 // fully transparent, reads as white
        val dest = FloatArray(AnimeMath.inputFloats)
        AnimeMath.writeNchw(pixels, dest)
        assertEquals(1f, dest[0], 1e-6f)
        assertEquals(AnimeMath.normalize(0x80), dest[plane], 1e-6f)
        assertEquals(-1f, dest[2 * plane], 1e-6f)
        assertEquals(1f, dest[1], 1e-6f)
        assertEquals(1f, dest[plane + 1], 1e-6f)
        assertEquals(1f, dest[2 * plane + 1], 1e-6f)
        assertEquals(-1f, dest[2], 1e-6f)
    }

    @Test
    fun packsIntoANativeOrderBuffer() {
        val nchw = FloatArray(AnimeMath.inputFloats) { index -> (index % 7).toFloat() }
        val buffer = ByteBuffer.allocateDirect(AnimeMath.inputFloats * 4).order(ByteOrder.nativeOrder())
        AnimeMath.pack(nchw, buffer)
        assertEquals(0, buffer.position())
        assertEquals(6f, buffer.asFloatBuffer().get(6), 0f)
    }

    @Test
    fun scoresAreTheNetworkProbabilities() {
        val scores = AnimeMath.scores(floatArrayOf(0.97f, 0.03f))
        assertEquals(0.97f, scores.getValue(AnimeMath.LABEL_ANIME), 1e-6f)
        assertEquals(0.03f, scores.getValue(AnimeMath.LABEL_REAL), 1e-6f)
        // Logits instead of probabilities mean the wrong model or conversion.
        assertThrows(IllegalArgumentException::class.java) { AnimeMath.scores(floatArrayOf(4.2f, -3.1f)) }
        assertThrows(IllegalArgumentException::class.java) { AnimeMath.scores(floatArrayOf(Float.NaN, 1f)) }
        assertThrows(IllegalArgumentException::class.java) { AnimeMath.scores(floatArrayOf(1f)) }
    }
}
