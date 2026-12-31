package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.music.MusicInstrumentHead
import com.useinoski.gallerycleanup.detection.music.MusicMath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMathTest {
    /** Hears instruments in every window, so only the Music and Chant rules decide. */
    private val always = MusicInstrumentHead(FloatArray(MusicMath.CLASS_COUNT), bias = 1f)

    @Test
    fun stereoPcmIsAveragedToMonoBetweenMinusOneAndOne() {
        val pcm = shortArrayOf(32767, -32768, 16384, 16384)
        val mono = MusicMath.monoFromPcm16(pcm, pcm.size, channels = 2)
        assertEquals(2, mono.size)
        assertEquals(0f, mono[0], 0.001f)
        assertEquals(0.5f, mono[1], 0.001f)
    }

    @Test
    fun resamplingKeepsSpeechRangeTonesAndRemovesTonesAboveEightKilohertz() {
        val kept = MusicMath.resample(tone(1_000.0, 48_000), 48_000)
        val removed = MusicMath.resample(tone(11_000.0, 48_000), 48_000)
        assertEquals(16_000, kept.size)
        assertEquals(rms(tone(1_000.0, 16_000)), rms(kept), 0.02f)
        assertTrue("11 kHz should be filtered, rms ${rms(removed)}", rms(removed) < 0.02f)
    }

    @Test
    fun oddRatesAndUpsamplingGiveTheRightLength() {
        assertEquals(16_000, MusicMath.resample(tone(440.0, 44_100), 44_100).size)
        assertEquals(16_000, MusicMath.resample(tone(440.0, 22_050), 22_050).size)
        assertEquals(16_000, MusicMath.resample(tone(440.0, 8_000), 8_000).size)
        assertEquals(16_000, MusicMath.resample(tone(440.0, 16_000), 16_000).size)
    }

    @Test
    fun clipsAreCutIntoWholeWindowsAndAShortTailIsDropped() {
        val w = MusicMath.WINDOW_SAMPLES
        assertEquals(0, MusicMath.windows(FloatArray(0)).size)
        assertEquals(1, MusicMath.windows(FloatArray(100)).size) // a very short file still gets one
        assertEquals(1, MusicMath.windows(FloatArray(w + w / 4)).size)
        assertEquals(2, MusicMath.windows(FloatArray(w + w * 3 / 4)).size)
        assertTrue(MusicMath.windows(FloatArray(w * 3)).all { window -> window.size == w })
    }

    @Test
    fun oneStrayMusicWindowDoesNotMakeTheWholeFileMusic() {
        val scores = listOf(window(music = 0.95f), window(music = 0.05f), window(music = 0.02f))
        val summary = MusicMath.summarize(scores, always)
        assertEquals(0.05f, summary.getValue(MusicMath.MUSIC), 1e-6f)
        assertEquals(1f / 3f, summary.getValue(MusicMath.MUSIC_SHARE), 1e-6f)
        assertEquals(3f, summary.getValue(MusicMath.WINDOWS), 0f)
    }

    @Test
    fun twoMusicWindowsCountAndInstrumentsAreSummarisedTheSameWay() {
        val scores = listOf(
            window(music = 0.9f, instrument = 0.6f),
            window(music = 0.8f, instrument = 0.4f),
            window(music = 0.1f, speech = 0.9f),
        )
        val summary = MusicMath.summarize(scores, always)
        assertEquals(0.8f, summary.getValue(MusicMath.MUSIC), 1e-6f)
        assertEquals(0.4f, summary.getValue(MusicMath.INSTRUMENT), 1e-6f)
        assertEquals(0.3f, summary.getValue(MusicMath.SPEECH), 1e-6f)
    }

    @Test
    fun aSingleWindowUsesItsOwnScoreAndNoWindowsIsSilence() {
        assertEquals(0.7f, MusicMath.summarize(listOf(window(music = 0.7f)), always).getValue(MusicMath.MUSIC), 1e-6f)
        assertEquals(0f, MusicMath.summarize(emptyList(), always).getValue(MusicMath.MUSIC), 0f)
    }

    @Test
    fun recitationWindowsTheModelAlsoCallsMusicDoNotCount() {
        val scores = listOf(
            window(music = 0.74f, chant = 0.26f),
            window(music = 0.60f, chant = 0.15f),
            window(music = 0.90f, chant = 0.0f),
            window(music = 0.05f, chant = 0.40f),
        )
        assertEquals(0.25f, MusicMath.summarize(scores, always).getValue(MusicMath.MUSIC_SHARE), 1e-6f)
    }

    @Test
    fun musicWithoutInstrumentsDoesNotCount() {
        // A head that listens only to the first instrument class of [window].
        val weights = FloatArray(MusicMath.CLASS_COUNT).also { it[MusicMath.INSTRUMENT_CLASSES.first + 3] = 1f }
        val head = MusicInstrumentHead(weights, bias = 0f)
        val scores = listOf(
            window(music = 0.95f, instrument = 0.9f),
            window(music = 0.95f, instrument = 0.1f),
            window(music = 0.95f),
            window(music = 0.2f, instrument = 0.9f), // instruments alone do not make a window music
        )
        val summary = MusicMath.summarize(scores, head)
        assertEquals(0.25f, summary.getValue(MusicMath.MUSIC_SHARE), 1e-6f)
        assertEquals(0.95f, summary.getValue(MusicMath.MUSIC), 1e-6f)
    }

    private fun window(music: Float = 0f, instrument: Float = 0f, speech: Float = 0f, chant: Float = 0f): FloatArray =
        FloatArray(MusicMath.CLASS_COUNT).also { scores ->
            scores[MusicMath.CHANT_CLASSES.first] = chant
            scores[MusicMath.MUSIC_CLASS] = music
            scores[MusicMath.INSTRUMENT_CLASSES.first + 3] = instrument
            scores[MusicMath.SPEECH_CLASS] = speech
        }

    private fun tone(hz: Double, rate: Int): FloatArray =
        FloatArray(rate) { i -> (0.5 * sin(2 * PI * hz * i / rate)).toFloat() }

    // Skips the filter's edges, where the window is cut short.
    private fun rms(x: FloatArray): Float {
        val middle = x.copyOfRange(x.size / 10, x.size * 9 / 10)
        return sqrt(middle.map { v -> v * v }.average()).toFloat()
    }

    /** The filter worked out afresh for every output sample: slow, and the reference for the table. */
    private fun directResample(input: FloatArray, inRate: Int): FloatArray {
        val ratio = inRate / 16_000.0
        val cutoff = 0.5 * 0.92 / ratio
        val halfWidth = 8.0 / (2.0 * cutoff)
        return FloatArray((input.size / ratio).toInt()) { i ->
            val centre = i * ratio
            var sum = 0.0
            var weights = 0.0
            for (k in input.indices) {
                val t = k - centre
                if (abs(t) >= halfWidth) continue
                val x = 2.0 * cutoff * t
                val sinc = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
                val phase = PI * (t / halfWidth + 1.0)
                val w = sinc * (0.42 - 0.5 * cos(phase) + 0.08 * cos(2.0 * phase))
                sum += input[k] * w
                weights += w
            }
            (sum / weights).toFloat()
        }
    }

    @Test
    fun theFilterTableGivesTheSameSoundAsTheFormula() {
        val random = Random(1)
        for (rate in listOf(22_050, 24_000, 32_000, 44_100, 48_000, 96_000)) {
            val input = FloatArray(2_000) { random.nextFloat() * 2f - 1f }
            val expected = directResample(input, rate)
            val actual = MusicMath.resample(input, rate)
            assertEquals(expected.size, actual.size)
            for (i in expected.indices) assertEquals("$rate Hz, sample $i", expected[i], actual[i], 1e-4f)
        }
    }
}
