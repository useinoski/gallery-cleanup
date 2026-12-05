package com.useinoski.gallerycleanup.detection.drink

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * Versions and asset names for [AlcoholGamblingDetector].
 *
 * The feature model is MediaPipe's EfficientNet-Lite2 int8 ImageNet
 * classifier with one change: the subgraph output points at the 1280-wide
 * pooled features (tensor 211, `head/Squeeze1`) instead of the softmax. The
 * weights are untouched. Two logistic heads, trained on Open Images photos,
 * turn those features into an alcohol score and a gambling score.
 *
 * Bump [MODEL_VERSION] when the model, the heads, or the preprocessing
 * changes. Thresholds live in the app's FlagPolicy, not here.
 */
internal object AlcoholGamblingVersions {
    const val ID = "tahir-alcohol-gambling"
    const val MODEL_VERSION = "effnet-lite2-int8-openimages-heads-v2-squash260"

    const val MODEL_ASSET = "alcohol_gambling_effnet_lite2_int8.tflite"
    const val MODEL_SHA256 = "2d2e3926ebef149e1f79476dd136a624e19e43d66e8e0a4374a7b637407b6567"
    const val MODEL_BYTE_SIZE = 7_165_461L

    const val HEADS_ASSET = "alcohol_gambling_heads.bin"
    const val HEADS_SHA256 = "5a5488dce4af9cec425865731cb40ac9ead9fbe9b692229f3338c226fc12de3d"

    const val INPUT_SIZE = 260
    const val FEATURES = 1280
}

/**
 * Two logistic heads over the feature vector. The asset holds little-endian
 * float32 values: alcohol weights (1280), alcohol bias, gambling weights
 * (1280), gambling bias.
 */
internal class AlcoholGamblingHeads(
    private val alcoholWeights: FloatArray,
    private val alcoholBias: Float,
    private val gamblingWeights: FloatArray,
    private val gamblingBias: Float,
) {
    init {
        require(alcoholWeights.size == AlcoholGamblingVersions.FEATURES)
        require(gamblingWeights.size == AlcoholGamblingVersions.FEATURES)
    }

    fun scores(features: FloatArray): Map<String, Float> {
        require(features.size == AlcoholGamblingVersions.FEATURES) {
            "expected ${AlcoholGamblingVersions.FEATURES} features, got ${features.size}"
        }
        return linkedMapOf(
            AlcoholGamblingDetector.ALCOHOL to sigmoid(dot(features, alcoholWeights) + alcoholBias),
            AlcoholGamblingDetector.GAMBLING to sigmoid(dot(features, gamblingWeights) + gamblingBias),
        )
    }

    companion object {
        const val BYTE_SIZE = (AlcoholGamblingVersions.FEATURES + 1) * 2 * Float.SIZE_BYTES

        fun parse(bytes: ByteArray): AlcoholGamblingHeads {
            require(bytes.size == BYTE_SIZE) { "heads asset is ${bytes.size} bytes, expected $BYTE_SIZE" }
            val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val n = AlcoholGamblingVersions.FEATURES
            val alcohol = FloatArray(n).also { floats.get(it) }
            val alcoholBias = floats.get()
            val gambling = FloatArray(n).also { floats.get(it) }
            val gamblingBias = floats.get()
            return AlcoholGamblingHeads(alcohol, alcoholBias, gambling, gamblingBias)
        }
    }
}

internal object AlcoholGamblingMath {
    /** ARGB pixels to the model's uint8 RGB input, row by row. Alpha is dropped. */
    fun packRgb(pixels: IntArray, out: ByteBuffer) {
        require(out.capacity() >= pixels.size * 3) { "input buffer too small" }
        out.clear()
        for (pixel in pixels) {
            out.put(((pixel shr 16) and 0xFF).toByte())
            out.put(((pixel shr 8) and 0xFF).toByte())
            out.put((pixel and 0xFF).toByte())
        }
        out.rewind()
    }

    /** int8 output to floats: (q - zeroPoint) * scale. */
    fun dequantize(quantized: ByteBuffer, scale: Float, zeroPoint: Int, out: FloatArray) {
        quantized.rewind()
        for (i in out.indices) {
            out[i] = (quantized.get().toInt() - zeroPoint) * scale
        }
    }
}

private fun dot(a: FloatArray, b: FloatArray): Float {
    var sum = 0.0
    for (i in a.indices) sum += a[i].toDouble() * b[i].toDouble()
    return sum.toFloat()
}

private fun sigmoid(x: Float): Float = (1.0 / (1.0 + exp(-x.toDouble()))).toFloat()
