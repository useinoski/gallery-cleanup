package com.useinoski.gallerycleanup.detection.drink

import android.content.Context
import android.graphics.Bitmap
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.MediaDetector
import com.useinoski.gallerycleanup.detection.image.requireUsableBitmap
import com.useinoski.gallerycleanup.detection.image.scaleSquash
import com.useinoski.gallerycleanup.detection.nsfw.checkOffMainThread
import com.useinoski.gallerycleanup.detection.nsfw.defaultCpuThreads
import com.useinoski.gallerycleanup.detection.nsfw.loadModelBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter

/**
 * Alcohol and gambling scores from an EfficientNet-Lite2 feature model plus
 * two small heads trained on Open Images photos (see
 * `tools/alcohol-gambling/README.md`).
 *
 * The Google ML Kit labeler has only four alcohol words (Alcohol, Wine, Bar,
 * Nightclub) and no beer, bottle, cocktail, or liquor label, so it missed
 * plain drink photos. This detector scores the whole photo instead.
 *
 * The whole photo is squashed to 260 x 260 (no crop), which is how the heads
 * were trained: a centre crop cut bottles off the edge of wide photos. The
 * interpreter runs on the CPU with XNNPACK. It is int8 with uint8 input, so
 * GPU delegates would mostly fall back anyway. Calls are serialised by a lock.
 *
 * [classify] returns [ALCOHOL] and [GAMBLING] probabilities in 0..1. It does
 * not apply a cutoff.
 */
class AlcoholGamblingDetector(
    context: Context,
    private val cpuThreads: Int = defaultCpuThreads(),
) : MediaDetector, AutoCloseable {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var interpreter: Interpreter? = null
    private var heads: AlcoholGamblingHeads? = null
    private var closed = false
    private val size = AlcoholGamblingVersions.INPUT_SIZE
    private val input = ByteBuffer.allocateDirect(size * size * 3).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(AlcoholGamblingVersions.FEATURES).order(ByteOrder.nativeOrder())
    private val features = FloatArray(AlcoholGamblingVersions.FEATURES)
    private val pixels = IntArray(size * size)

    override val id: String = AlcoholGamblingVersions.ID
    override val modelVersion: String = AlcoholGamblingVersions.MODEL_VERSION
    override val inputSizePx: Int = AlcoholGamblingVersions.INPUT_SIZE

    override suspend fun classify(input: Bitmap): DetectionResult = withContext(Dispatchers.Default) {
        checkOffMainThread()
        requireUsableBitmap(input)
        val scores = scaleSquash(input, size).use { scaled ->
            synchronized(lock) {
                check(!closed) { "detector is closed" }
                val runtime = interpreter()
                scaled.bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
                AlcoholGamblingMath.packRgb(pixels, this@AlcoholGamblingDetector.input)
                output.clear()
                runtime.run(this@AlcoholGamblingDetector.input, output)
                val quant = runtime.getOutputTensor(0).quantizationParams()
                AlcoholGamblingMath.dequantize(output, quant.scale, quant.zeroPoint, features)
                checkNotNull(heads).scores(features)
            }
        }
        DetectionResult(scores = scores, detectorId = id, modelVersion = modelVersion)
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            interpreter?.close()
            interpreter = null
        }
    }

    private fun interpreter(): Interpreter {
        interpreter?.let { return it }
        heads = AlcoholGamblingHeads.parse(
            appContext.assets.open(AlcoholGamblingVersions.HEADS_ASSET).use { it.readBytes() },
        )
        val options = Interpreter.Options()
            .setNumThreads(cpuThreads.coerceIn(1, 8))
            .setUseXNNPACK(true)
        val created = Interpreter(loadModelBuffer(appContext, AlcoholGamblingVersions.MODEL_ASSET), options)
        try {
            val inputTensor = created.getInputTensor(0)
            check(inputTensor.dataType() == DataType.UINT8) { "input type is ${inputTensor.dataType()}" }
            check(inputTensor.shape().contentEquals(intArrayOf(1, size, size, 3))) {
                "input shape is ${inputTensor.shape().contentToString()}"
            }
            val outputTensor = created.getOutputTensor(0)
            check(outputTensor.dataType() == DataType.INT8) { "output type is ${outputTensor.dataType()}" }
            check(outputTensor.shape().contentEquals(intArrayOf(1, AlcoholGamblingVersions.FEATURES))) {
                "output shape is ${outputTensor.shape().contentToString()}"
            }
        } catch (error: Throwable) {
            created.close()
            throw error
        }
        interpreter = created
        return created
    }

    companion object {
        const val ALCOHOL: String = "alcohol"
        const val GAMBLING: String = "gambling"
    }
}
