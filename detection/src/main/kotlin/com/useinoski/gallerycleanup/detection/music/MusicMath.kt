package com.useinoski.gallerycleanup.detection.music

/**
 * The pure part of the music check: turning decoded sound into the model's
 * input, and the model's per-window scores into one result. No Android
 * classes, so JVM tests cover all of it.
 *
 * The model is YAMNet (AudioSet's 521 sound classes). It takes 0.975 s of
 * mono sound at 16 kHz ([WINDOW_SAMPLES] floats between -1 and 1) and
 * returns one probability per class.
 */
object MusicMath {
    const val SAMPLE_RATE = 16_000
    const val WINDOW_SAMPLES = 15_600
    const val CLASS_COUNT = 521

    /** AudioSet "Music". */
    const val MUSIC_CLASS = 132

    /** "Musical instrument" through "Scratching": every instrument class. */
    val INSTRUMENT_CLASSES: IntRange = 133..210

    /** Music genres ("Pop music" through "Scary music"). */
    val GENRE_CLASSES: IntRange = 211..276

    /** Speech. */
    const val SPEECH_CLASS = 0

    /** Singing, Choir, Yodeling, Chant, Mantra, Child singing, Synthetic singing, Rapping, Humming. */
    val VOICE_CLASSES: IntRange = 24..32

    /** A window counts as music when its Music score reaches this (for [MUSIC_SHARE]). */
    const val WINDOW_MUSIC_CUTOFF = 0.5f

    /** Chant and Mantra: what the model calls Quran recitation. */
    val CHANT_CLASSES: IntRange = 27..28

    /**
     * A window whose Chant or Mantra score reaches this is not counted as
     * music, even with a high Music score. Recitation windows the model also
     * calls music had a median Chant/Mantra of 0.15 to 0.26 (usein's three
     * recitations, 2026-12-06); instrumental and sung music had 0.00.
     */
    const val WINDOW_CHANT_LIMIT = 0.10f

    /** Result keys. */
    const val MUSIC = "music"
    const val MUSIC_SHARE = "music_share"
    const val INSTRUMENT = "instrument"
    const val VOICE = "voice"
    const val SPEECH = "speech"
    const val WINDOWS = "windows"

    /**
     * Interleaved 16-bit PCM (what Android's decoders return by default)
     * to mono floats in [-1, 1]. Channels are averaged.
     */
    fun monoFromPcm16(pcm: ShortArray, length: Int, channels: Int): FloatArray {
        require(channels > 0) { "channels must be positive" }
        val frames = length / channels
        val out = FloatArray(frames)
        var index = 0
        for (frame in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) sum += pcm[index++]
            out[frame] = sum / (channels * 32768f)
        }
        return out
    }

    /** Interleaved float PCM to mono. Same as [monoFromPcm16] for decoders that output floats. */
    fun monoFromFloat(pcm: FloatArray, length: Int, channels: Int): FloatArray {
        require(channels > 0) { "channels must be positive" }
        val frames = length / channels
        val out = FloatArray(frames)
        var index = 0
        for (frame in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) sum += pcm[index++]
            out[frame] = sum / channels
        }
        return out
    }

    /**
     * Mono sound at [inRate] to [outRate] ([SAMPLE_RATE] by default).
     *
     * Downsampling first removes sound above the new Nyquist limit with a
     * windowed-sinc low-pass filter (Blackman window, [SINC_ZERO_CROSSINGS]
     * zero crossings each side), evaluated at each output time. Without it,
     * high notes (a trumpet, cymbals) fold back into the range the model
     * listens to and music scores drop: a plain averaging filter lost 0.35
     * on a trumpet track, this matches ffmpeg's resampler within a few
     * hundredths. Upsampling (a rare 8 kHz voice track) interpolates.
     */
    fun resample(input: FloatArray, inRate: Int, outRate: Int = SAMPLE_RATE): FloatArray {
        require(inRate > 0 && outRate > 0) { "rates must be positive" }
        if (input.isEmpty()) return input
        if (inRate == outRate) return input.copyOf()
        val ratio = inRate.toDouble() / outRate
        val outLength = (input.size / ratio).toInt()
        val out = FloatArray(outLength)
        if (ratio < 1.0) {
            for (i in 0 until outLength) {
                val position = i * ratio
                val left = position.toInt().coerceAtMost(input.size - 1)
                val right = (left + 1).coerceAtMost(input.size - 1)
                val t = (position - left).toFloat()
                out[i] = input[left] * (1 - t) + input[right] * t
            }
            return out
        }
        val filter = lowPass(inRate, outRate)
        for (i in 0 until outLength) {
            // The output time is a whole input sample plus one of a few fractions.
            val position = i.toLong() * inRate
            val weights = filter.weights[((position % outRate) / filter.step).toInt()]
            val start = (position / outRate).toInt() + filter.first
            var sum = 0f
            if (start >= 0 && start + weights.size <= input.size) {
                for (k in weights.indices) sum += input[start + k] * weights[k]
                out[i] = sum
            } else {
                // At either end only part of the filter has sound under it.
                var used = 0f
                for (k in weights.indices) {
                    val at = start + k
                    if (at < 0 || at >= input.size) continue
                    sum += input[at] * weights[k]
                    used += weights[k]
                }
                out[i] = if (used != 0f) sum / used else 0f
            }
        }
        return out
    }

    /**
     * The low-pass filter of [resample] for one pair of rates. An output
     * sample falls on one of a few fractions between two input samples (160
     * for 44.1 kHz, one for 48 kHz), so the weights are worked out once per
     * fraction. Working them out for every sample took 6 s per file on an
     * emulator, 50 times longer than the model.
     *
     * [weights] has one row per fraction, each adding up to 1. A row starts
     * [first] samples from the whole input sample. [step] is the size of one
     * fraction in units of 1/outRate.
     */
    private class LowPass(val first: Int, val step: Int, val weights: Array<FloatArray>)

    private fun lowPass(inRate: Int, outRate: Int): LowPass {
        val step = gcd(inRate, outRate)
        // Cut-off in cycles per input sample, a little under the output Nyquist.
        val cutoff = 0.5 * LOWPASS_FRACTION * outRate / inRate
        val halfWidth = SINC_ZERO_CROSSINGS / (2.0 * cutoff)
        val first = -kotlin.math.floor(halfWidth).toInt()
        val last = kotlin.math.floor(halfWidth).toInt() + 1
        val rows = Array(outRate / step) { phase ->
            val centre = (phase.toDouble() * step) / outRate
            val row = DoubleArray(last - first + 1) { k ->
                val t = first + k - centre
                sinc(2.0 * cutoff * t) * blackman(t / halfWidth)
            }
            val total = row.sum()
            FloatArray(row.size) { k -> (row[k] / total).toFloat() }
        }
        return LowPass(first, step, rows)
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** Share of the output Nyquist frequency the low-pass filter keeps. */
    private const val LOWPASS_FRACTION = 0.92

    /** Filter length: sinc zero crossings on each side of an output sample. */
    private const val SINC_ZERO_CROSSINGS = 8.0

    private fun sinc(x: Double): Double =
        if (x == 0.0) 1.0 else kotlin.math.sin(Math.PI * x) / (Math.PI * x)

    /** Blackman window over [-1, 1]; 0 outside. */
    private fun blackman(x: Double): Double {
        if (x <= -1.0 || x >= 1.0) return 0.0
        val phase = Math.PI * (x + 1.0)
        return 0.42 - 0.5 * kotlin.math.cos(phase) + 0.08 * kotlin.math.cos(2.0 * phase)
    }

    /**
     * Cuts a 16 kHz clip into whole model windows. A tail shorter than half
     * a window is dropped; a longer tail is padded with silence, so a
     * 1.5 s voice note still gets two windows.
     */
    fun windows(clip: FloatArray): List<FloatArray> {
        val result = ArrayList<FloatArray>()
        var start = 0
        while (start < clip.size) {
            val left = clip.size - start
            if (left < WINDOW_SAMPLES / 2 && result.isNotEmpty()) break
            val window = FloatArray(WINDOW_SAMPLES)
            System.arraycopy(clip, start, window, 0, minOf(left, WINDOW_SAMPLES))
            result += window
            start += WINDOW_SAMPLES
        }
        return result
    }

    /**
     * One result from the scores of every window that was listened to.
     *
     * - [MUSIC]: the second-highest Music score (the highest when there is
     *   only one window). One odd window, a ringtone or a car passing, does
     *   not make a whole video music.
     * - [MUSIC_SHARE]: share of windows whose Music score reached
     *   [WINDOW_MUSIC_CUTOFF] while Chant and Mantra stayed under
     *   [WINDOW_CHANT_LIMIT], and where [head] hears instruments. Voices
     *   alone are not music in this app. This is what the scan decides on.
     * - [INSTRUMENT]: the same second-highest rule, on each window's
     *   strongest instrument or genre class. Voice alone (recitation, a
     *   voice-only nasheed) keeps this low even when Music is high.
     * - [VOICE]: mean of each window's strongest singing or chant class.
     * - [SPEECH]: mean Speech score.
     * - [WINDOWS]: how many windows were scored.
     *
     * No windows (a silent or soundless file) gives all zeros.
     */
    fun summarize(windowScores: List<FloatArray>, head: MusicInstrumentHead): Map<String, Float> {
        if (windowScores.isEmpty()) {
            return mapOf(
                MUSIC to 0f, MUSIC_SHARE to 0f, INSTRUMENT to 0f,
                VOICE to 0f, SPEECH to 0f, WINDOWS to 0f,
            )
        }
        val music = FloatArray(windowScores.size)
        val instrument = FloatArray(windowScores.size)
        var voice = 0f
        var speech = 0f
        var musicWindows = 0
        windowScores.forEachIndexed { index, scores ->
            require(scores.size >= CLASS_COUNT) { "expected $CLASS_COUNT scores, got ${scores.size}" }
            music[index] = scores[MUSIC_CLASS]
            if (
                scores[MUSIC_CLASS] >= WINDOW_MUSIC_CUTOFF &&
                maxIn(scores, CHANT_CLASSES) < WINDOW_CHANT_LIMIT &&
                head.hearsInstruments(scores)
            ) {
                musicWindows++
            }
            instrument[index] = maxOf(maxIn(scores, INSTRUMENT_CLASSES), maxIn(scores, GENRE_CLASSES))
            voice += maxIn(scores, VOICE_CLASSES)
            speech += scores[SPEECH_CLASS]
        }
        val n = windowScores.size.toFloat()
        return mapOf(
            MUSIC to secondHighest(music),
            MUSIC_SHARE to musicWindows / n,
            INSTRUMENT to secondHighest(instrument),
            VOICE to voice / n,
            SPEECH to speech / n,
            WINDOWS to n,
        )
    }

    /** The second-highest value, or the only one. */
    internal fun secondHighest(values: FloatArray): Float {
        if (values.isEmpty()) return 0f
        if (values.size == 1) return values[0]
        var first = Float.NEGATIVE_INFINITY
        var second = Float.NEGATIVE_INFINITY
        for (value in values) {
            if (value > first) {
                second = first
                first = value
            } else if (value > second) {
                second = value
            }
        }
        return second
    }

    private fun maxIn(scores: FloatArray, range: IntRange): Float {
        var best = 0f
        for (i in range) if (scores[i] > best) best = scores[i]
        return best
    }
}
