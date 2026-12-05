package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingDetector
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingHeads
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingMath
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingVersions
import java.io.File
import java.nio.ByteBuffer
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
        assertEquals(0.0073444f, zeros.getValue(AlcoholGamblingDetector.ALCOHOL), 1e-5f)
        assertEquals(0.0018158f, zeros.getValue(AlcoholGamblingDetector.GAMBLING), 1e-5f)
        val ones = heads.scores(FloatArray(AlcoholGamblingVersions.FEATURES) { 1f })
        assertEquals(0.1427700f, ones.getValue(AlcoholGamblingDetector.ALCOHOL), 1e-4f)
        assertEquals(0.0173894f, ones.getValue(AlcoholGamblingDetector.GAMBLING), 1e-4f)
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
    fun pixelsArePackedAsRgbWithoutAlpha() {
        val buffer = ByteBuffer.allocate(6)
        AlcoholGamblingMath.packRgb(intArrayOf(0x80FF1020.toInt(), 0xFF0000FF.toInt()), buffer)
        val bytes = ByteArray(6).also { buffer.get(it) }
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x10, 0x20, 0, 0, 0xFF.toByte()), bytes)
    }

    @Test
    fun int8FeaturesAreDequantized() {
        val quantized = ByteBuffer.wrap(byteArrayOf(-128, 0, 127))
        val out = FloatArray(3)
        AlcoholGamblingMath.dequantize(quantized, scale = 0.5f, zeroPoint = -128, out = out)
        assertArrayEquals(floatArrayOf(0f, 64f, 127.5f), out, 0f)
        assertTrue(out.all { it >= 0f })
    }
}
