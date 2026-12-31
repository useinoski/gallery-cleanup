package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.music.MusicInstrumentHead
import com.useinoski.gallerycleanup.detection.music.MusicMath
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicInstrumentHeadTest {
    private val headFile = File("src/main/assets/${MusicInstrumentHead.ASSET_NAME}")

    @Test
    fun bundledHeadMatchesTheTrainedFile() {
        assertEquals(MusicInstrumentHead.BYTE_SIZE.toLong(), headFile.length())
        val hex = MessageDigest.getInstance("SHA-256").digest(headFile.readBytes())
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        assertEquals(MusicInstrumentHead.SHA256, hex)
    }

    @Test
    fun headMatchesTheTrainingScript() {
        // Reference values computed in numpy from the same asset.
        val head = MusicInstrumentHead.parse(headFile.readBytes())
        assertEquals(41.6425f, head.score(FloatArray(MusicMath.CLASS_COUNT) { 0.5f }), 1e-2f)
        assertEquals(-6.8896f, head.score(FloatArray(MusicMath.CLASS_COUNT)), 1e-2f)
        assertEquals(-0.5977f, head.score(scores(MusicMath.MUSIC_CLASS to 0.9f, 24 to 0.6f)), 1e-2f)
        assertEquals(3.7154f, head.score(scores(MusicMath.MUSIC_CLASS to 0.9f, 157 to 0.4f, 161 to 0.5f)), 1e-2f)
    }

    @Test
    fun theCutoffIsInclusiveAndCertainScoresStayFinite() {
        val zero = MusicInstrumentHead(FloatArray(MusicMath.CLASS_COUNT), bias = 0f)
        assertTrue(zero.hearsInstruments(FloatArray(MusicMath.CLASS_COUNT)))
        val under = MusicInstrumentHead(FloatArray(MusicMath.CLASS_COUNT), bias = -0.001f)
        assertFalse(under.hearsInstruments(FloatArray(MusicMath.CLASS_COUNT)))
        val one = MusicInstrumentHead(FloatArray(MusicMath.CLASS_COUNT) { 1f }, bias = 0f)
        assertTrue(one.score(FloatArray(MusicMath.CLASS_COUNT) { 1f }).isFinite())
        assertTrue(one.score(FloatArray(MusicMath.CLASS_COUNT)).isFinite())
    }

    @Test(expected = IllegalArgumentException::class)
    fun aTruncatedHeadIsRejected() {
        MusicInstrumentHead.parse(ByteArray(MusicInstrumentHead.BYTE_SIZE - 4))
    }

    private fun scores(vararg heard: Pair<Int, Float>): FloatArray =
        FloatArray(MusicMath.CLASS_COUNT).also { all -> heard.forEach { (index, score) -> all[index] = score } }
}
