package com.useinoski.gallerycleanup.detection.music

import android.content.Context
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.nsfw.checkOffMainThread
import com.useinoski.gallerycleanup.detection.nsfw.loadModelBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter

/**
 * Hears music in a sound track, with Google's YAMNet bundled as a 4 MB
 * LiteRT model (Apache-2.0, from MediaPipe's audio classifier). Everything
 * runs on the phone; nothing is sent anywhere.
 *
 * [classify] takes clips of mono 16 kHz sound (see [MusicMath.resample]),
 * scores each 0.975 s window and returns [MusicMath.summarize], which counts
 * only windows with instruments ([MusicInstrumentHead]). It applies no
 * cutoff to the file; the scan's FlagPolicy does.
 *
 * Not a [com.useinoski.gallerycleanup.detection.MediaDetector]: that
 * interface takes a picture. Same pattern otherwise: one interpreter, made
 * on the first call and reused, calls take turns on [lock].
 */
class MusicDetector(
    context: Context,
    private val cpuThreads: Int = DEFAULT_THREADS,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var interpreter: Interpreter? = null
    private val head: MusicInstrumentHead by lazy {
        MusicInstrumentHead.parse(appContext.assets.open(MusicInstrumentHead.ASSET_NAME).use { it.readBytes() })
    }
    private var closed = false
    private val inputBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(MusicMath.WINDOW_SAMPLES * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(MusicMath.CLASS_COUNT) }

    val id: String = ID
    val modelVersion: String = MODEL_VERSION

    /**
     * Scores [clips]. No clips, or clips too short for one window, give
     * all-zero scores: a video with no sound has no music.
     */
    suspend fun classify(clips: List<FloatArray>): DetectionResult = withContext(Dispatchers.Default) {
        checkOffMainThread()
        val windowScores = ArrayList<FloatArray>()
        for (clip in clips) {
            for (window in MusicMath.windows(clip)) {
                windowScores += synchronized(lock) {
                    check(!closed) { "detector is closed" }
                    inputBuffer.clear()
                    inputBuffer.asFloatBuffer().put(window)
                    inputBuffer.rewind()
                    output[0].fill(0f)
                    interpreter().run(inputBuffer, output)
                    output[0].copyOf()
                }
            }
        }
        DetectionResult(
            scores = MusicMath.summarize(windowScores, head),
            detectorId = id,
            modelVersion = modelVersion,
        )
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            interpreter?.close()
            interpreter = null
        }
    }

    /** Call with [lock] held. */
    private fun interpreter(): Interpreter {
        interpreter?.let { return it }
        val options = Interpreter.Options()
            .setNumThreads(cpuThreads.coerceIn(1, 4))
            .setUseXNNPACK(true)
        val created = Interpreter(loadModelBuffer(appContext, ASSET_NAME), options)
        try {
            val input = created.getInputTensor(0)
            check(input.dataType() == DataType.FLOAT32) { "music input type is ${input.dataType()}" }
            check(input.shape().contentEquals(intArrayOf(MusicMath.WINDOW_SAMPLES))) {
                "music input shape is ${input.shape().contentToString()}"
            }
            val out = created.getOutputTensor(0)
            check(out.dataType() == DataType.FLOAT32) { "music output type is ${out.dataType()}" }
            check(out.shape().contentEquals(intArrayOf(1, MusicMath.CLASS_COUNT))) {
                "music output shape is ${out.shape().contentToString()}"
            }
        } catch (error: Throwable) {
            created.close()
            throw error
        }
        interpreter = created
        return created
    }

    companion object {
        const val ID = "yamnet-music"

        /**
         * Model plus preprocessing (resampler, window rule, instrument head, summary). Change it when either changes.
         * v2: recitation (Chant/Mantra) windows do not count toward the music share.
         * v3: only windows with instruments count ([MusicInstrumentHead]); voices alone do not.
         */
        const val MODEL_VERSION = "yamnet-f32-mediapipe1|v3"
        const val ASSET_NAME = "yamnet_float32_mediapipe_v1.tflite"

        /** storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite, unmodified. */
        const val BYTE_SIZE = 4_126_810L
        const val SHA256 = "4d8b4a53282dc83ef04e3e7dbc4fbc98082e34e44ed798e16c3a0cdd4c584faf"
        private const val DEFAULT_THREADS = 2
    }
}
