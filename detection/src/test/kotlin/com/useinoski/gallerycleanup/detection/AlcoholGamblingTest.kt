package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingDetector
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingHeads
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingMath
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingVersions
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlcoholGamblingTest {
    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }

    @Test
    fun bundledAssetsMatchTheTrainedFiles() {
        val model = File("src/main/assets/${AlcoholGamblingVersions.MODEL_ASSET}")
        assertEquals(AlcoholGamblingVersions.MODEL_BYTE_SIZE, model.length())
        assertEquals("TFL3", model.readBytes().copyOfRange(4, 8).toString(Charsets.US_ASCII))
        assertEquals(AlcoholGamblingVersions.MODEL_SHA256, sha256(model))

        val heads = File("src/main/assets/${AlcoholGamblingVersions.HEADS_ASSET}")
        assertEquals(AlcoholGamblingHeads.BYTE_SIZE.toLong(), heads.length())
        assertEquals(AlcoholGamblingVersions.HEADS_SHA256, sha256(heads))
    }

    @Test
    fun headsMatchTheTrainingScript() {
        // Reference values computed in numpy from the same asset.
        val heads = AlcoholGamblingHeads.parse(
            File("src/main/assets/${AlcoholGamblingVersions.HEADS_ASSET}").readBytes(),
        )
        val zeros = heads.scores(FloatArray(AlcoholGamblingVersions.FEATURES))
        assertEquals(0.0014486f, zeros.getValue(AlcoholGamblingDetector.ALCOHOL), 1e-5f)
        assertEquals(0.0003290f, zeros.getValue(AlcoholGamblingDetector.GAMBLING), 1e-5f)
        val tenths = heads.scores(FloatArray(AlcoholGamblingVersions.FEATURES) { 0.1f })
        assertEquals(0.0021571f, tenths.getValue(AlcoholGamblingDetector.ALCOHOL), 1e-5f)
        assertEquals(0.0003985f, tenths.getValue(AlcoholGamblingDetector.GAMBLING), 1e-5f)
        assertEquals(
            listOf(AlcoholGamblingDetector.ALCOHOL, AlcoholGamblingDetector.GAMBLING),
            zeros.keys.toList(),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun aTruncatedHeadsFileIsRejected() {
        AlcoholGamblingHeads.parse(ByteArray(AlcoholGamblingHeads.BYTE_SIZE - 4))
    }

    @Test
    fun pixelsArePackedAsFloatRgbWithoutAlpha() {
        val buffer = ByteBuffer.allocate(6 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
        AlcoholGamblingMath.packRgb(intArrayOf(0x80FF1020.toInt(), 0xFF0000FF.toInt()), buffer)
        val floats = FloatArray(6).also { buffer.asFloatBuffer().get(it) }
        assertArrayEquals(floatArrayOf(255f, 16f, 32f, 0f, 0f, 255f), floats, 0f)
        assertTrue(floats.all { it in 0f..255f })
    }
}
