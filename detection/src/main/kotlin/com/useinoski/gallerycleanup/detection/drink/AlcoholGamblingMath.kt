package com.useinoski.gallerycleanup.detection.drink

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * Versions and asset names for [AlcoholGamblingDetector].
 *
 * The feature model is Keras EfficientNetV2-B2 with its ImageNet weights,
 * cut at the 1408-wide average-pooled features and converted to LiteRT with
 * dynamic-range int8 weights. It takes float RGB in 0..255 (the model does
 * its own normalisation). Two logistic heads, trained on Open Images and
 * synthetic photos, turn those features into an alcohol score and a
 * gambling score. v1 and v2 used EfficientNet-Lite2, which could not tell a
 * coffee in a glass from a beer.
 *
 * Bump [MODEL_VERSION] when the model, the heads, or the preprocessing
 * changes. Thresholds live in the app's FlagPolicy, not here.
 */
internal object AlcoholGamblingVersions {
    const val ID = "tahir-alcohol-gambling"
    const val MODEL_VERSION = "effnetv2-b2-dynint8-openimages-heads-v4-squash260"

    const val MODEL_ASSET = "alcohol_gambling_effnetv2_b2_dynint8.tflite"
    const val MODEL_SHA256 = "6f02cf9970443dec388ccfdd2a4117889faa7d8730baf6d6524153e4a72945a7"
    const val MODEL_BYTE_SIZE = 9_694_248L

    const val HEADS_ASSET = "alcohol_gambling_heads.bin"
    const val HEADS_SHA256 = "84ec7073267a8249c1fa4b1e948d1e90f51396f489f027c0f5254ac2c0ee0d49"

    const val INPUT_SIZE = 260
    const val FEATURES = 1408
}

/**
 * Two logistic heads over the feature vector. The asset holds little-endian
 * float32 values: alcohol weights (1408), alcohol bias, gambling weights
 * (1408), gambling bias.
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
    /**
     * ARGB pixels to the model's float RGB input in 0..255, row by row
     * (NHWC). Alpha is dropped. [out] must use the platform byte order.
     */
    fun packRgb(pixels: IntArray, out: ByteBuffer) {
        require(out.capacity() >= pixels.size * 3 * Float.SIZE_BYTES) { "input buffer too small" }
        out.clear()
        for (pixel in pixels) {
            out.putFloat(((pixel shr 16) and 0xFF).toFloat())
            out.putFloat(((pixel shr 8) and 0xFF).toFloat())
            out.putFloat((pixel and 0xFF).toFloat())
        }
        out.rewind()
    }
}

private fun dot(a: FloatArray, b: FloatArray): Float {
    var sum = 0.0
    for (i in a.indices) sum += a[i].toDouble() * b[i].toDouble()
    return sum.toFloat()
}

private fun sigmoid(x: Float): Float = (1.0 / (1.0 + exp(-x.toDouble()))).toFloat()
