package com.useinoski.gallerycleanup.detection.anime

import android.content.Context
import android.graphics.Bitmap
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.MediaDetector
import com.useinoski.gallerycleanup.detection.image.requireUsableBitmap
import com.useinoski.gallerycleanup.detection.image.scaleSquash
import com.useinoski.gallerycleanup.detection.nsfw.checkOffMainThread
import com.useinoski.gallerycleanup.detection.nsfw.loadModelBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter

/**
 * Anime or real photo, from a small MobileNetV3 bundled as a LiteRT model.
 *
 * [classify] returns the two class probabilities keyed [LABEL_ANIME] and
 * [LABEL_REAL]. It does not apply a cutoff; the scan's FlagPolicy does.
 *
 * The model is about 0.6 GFLOPs, so it runs on the CPU with XNNPACK. No GPU
 * delegate: that would need its own thread (see the NSFW detector) for a
 * model that already runs in tens of milliseconds. One interpreter is
 * created on the first call and reused; calls take turns on [lock], because
 * a LiteRT interpreter is not safe to run from two threads at once.
 */
class AnimeStyleDetector(
    context: Context,
    private val cpuThreads: Int = DEFAULT_THREADS,
) : MediaDetector, AutoCloseable {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var interpreter: Interpreter? = null
    private var closed = false
    private val inputBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(AnimeMath.inputFloats * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(AnimeMath.labels.size) }

    override val id: String = AnimeVersions.ID
    override val modelVersion: String = AnimeVersions.MODEL_VERSION
    override val inputSizePx: Int = AnimeMath.INPUT_SIZE

    override suspend fun classify(input: Bitmap): DetectionResult = withContext(Dispatchers.Default) {
        checkOffMainThread()
        val nchw = preprocess(input)
        val probabilities = synchronized(lock) {
            check(!closed) { "detector is closed" }
            AnimeMath.pack(nchw, inputBuffer)
            output[0].fill(0f)
            interpreter().run(inputBuffer, output)
            output[0].copyOf()
        }
        DetectionResult(
            scores = AnimeMath.scores(probabilities),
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
        val created = Interpreter(loadModelBuffer(appContext, AnimeVersions.ASSET_NAME), options)
        try {
            validate(created)
        } catch (error: Throwable) {
            created.close()
            throw error
        }
        interpreter = created
        return created
    }

    private fun validate(interpreter: Interpreter) {
        val input = interpreter.getInputTensor(0)
        check(input.dataType() == DataType.FLOAT32) { "anime input type is ${input.dataType()}" }
        check(
            input.shape().contentEquals(intArrayOf(1, 3, AnimeMath.INPUT_SIZE, AnimeMath.INPUT_SIZE)),
        ) { "anime input shape is ${input.shape().contentToString()}" }
        val out = interpreter.getOutputTensor(0)
        check(out.dataType() == DataType.FLOAT32) { "anime output type is ${out.dataType()}" }
        check(out.shape().contentEquals(intArrayOf(1, AnimeMath.labels.size))) {
            "anime output shape is ${out.shape().contentToString()}"
        }
    }

    private fun preprocess(input: Bitmap): FloatArray {
        requireUsableBitmap(input)
        val scaled = scaleSquash(input, AnimeMath.INPUT_SIZE)
        try {
            val size = AnimeMath.INPUT_SIZE
            val pixels = IntArray(size * size)
            scaled.bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
            val nchw = FloatArray(AnimeMath.inputFloats)
            AnimeMath.writeNchw(pixels, nchw)
            return nchw
        } finally {
            scaled.close()
        }
    }

    companion object {
        const val LABEL_ANIME: String = AnimeMath.LABEL_ANIME
        const val LABEL_REAL: String = AnimeMath.LABEL_REAL

        /** The same text as [modelVersion], for callers that track which model scored a row. */
        const val MODEL_VERSION: String = AnimeVersions.MODEL_VERSION
        private const val DEFAULT_THREADS = 2
    }
}
