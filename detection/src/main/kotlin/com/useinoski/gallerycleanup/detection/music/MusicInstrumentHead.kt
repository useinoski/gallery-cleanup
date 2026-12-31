package com.useinoski.gallerycleanup.detection.music

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ln

/**
 * Tells music with instruments from voices alone, in one model window.
 *
 * YAMNet's own Music score is high for voice-only nasheeds and a cappella
 * singing, and its instrument classes stay near zero on many full songs, so
 * no cutoff on them separates the two. This is one small logistic head on
 * all [MusicMath.CLASS_COUNT] scores (as log-odds), trained on free
 * recordings of voices, instruments, songs and speech
 * (`tools/music-check/train_head.py`).
 *
 * It only narrows the Music rule in [MusicMath.summarize]; it never makes a
 * window music by itself.
 */
class MusicInstrumentHead(private val weights: FloatArray, private val bias: Float) {
    init {
        require(weights.size == MusicMath.CLASS_COUNT) {
            "expected ${MusicMath.CLASS_COUNT} weights, got ${weights.size}"
        }
    }

    /** Log-odds that instruments play in this window, with the cutoff already taken off: 0 or more means yes. */
    fun score(scores: FloatArray): Float {
        require(scores.size >= weights.size) { "expected ${weights.size} scores, got ${scores.size}" }
        var sum = bias.toDouble()
        for (i in weights.indices) {
            val p = scores[i].toDouble().coerceIn(CLIP, 1.0 - CLIP)
            sum += weights[i] * ln(p / (1.0 - p))
        }
        return sum.toFloat()
    }

    fun hearsInstruments(scores: FloatArray): Boolean = score(scores) >= 0f

    companion object {
        const val ASSET_NAME = "music_instrument_head.bin"
        const val SHA256 = "add271b23ba774ad999762cf025b9e262e8e9d4cde478d3c315a09637bf8f654"

        /** Little-endian float32: one weight per class, then the bias. */
        const val BYTE_SIZE = (MusicMath.CLASS_COUNT + 1) * Float.SIZE_BYTES

        /** Scores are kept this far from 0 and 1, as in training. */
        private const val CLIP = 1e-5

        fun parse(bytes: ByteArray): MusicInstrumentHead {
            require(bytes.size == BYTE_SIZE) { "head asset is ${bytes.size} bytes, expected $BYTE_SIZE" }
            val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val weights = FloatArray(MusicMath.CLASS_COUNT).also { floats.get(it) }
            return MusicInstrumentHead(weights, floats.get())
        }
    }
}
