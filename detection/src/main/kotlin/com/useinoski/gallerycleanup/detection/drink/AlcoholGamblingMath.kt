package com.useinoski.gallerycleanup.detection.drink

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * Versions and asset names for [AlcoholGamblingDetector].
 *
 * The feature model is the image half of TinyCLIP ViT-40M/32 (LAION-400M),
 * a small CLIP model, converted to LiteRT with dynamic-range int8 weights.
 * It takes float RGB in 0..255 at 224 x 224 (the model does its own CLIP
 * normalisation) and returns a 512-wide unit-length image embedding. Two
 * logistic heads, trained on Open Images and synthetic photos, turn it into
 * an alcohol score and a gambling score. Earlier versions used
 * EfficientNet-Lite2 and EfficientNetV2-B2 ImageNet features, which flagged
 * selfies, pools, vans, and coffee on the A56.
 *
 * Bump [MODEL_VERSION] when the model, the heads, or the preprocessing
 * changes. Thresholds live in the app's FlagPolicy, not here.
 */
internal object AlcoholGamblingVersions {
    const val ID = "tahir-alcohol-gambling"
    const val MODEL_VERSION = "tinyclip-vit40m32-dynint8-openimages-heads-v5-squash224"

    const val MODEL_ASSET = "alcohol_gambling_tinyclip_vit40m_dynint8.tflite"
    const val MODEL_SHA256 = "da0dbb92687bb69fb08686038ae5096ea6192ab8c5bc370aa12ee26e5563589f"
    const val MODEL_BYTE_SIZE = 40_838_472L

    const val HEADS_ASSET = "alcohol_gambling_heads.bin"
    const val HEADS_SHA256 = "61e174b736e3edf5a0df7729933de9789e965a28966cc9c683a1f4037812a2f4"

    const val INPUT_SIZE = 224
    const val FEATURES = 512
}

/**
 * Two logistic heads over the feature vector. The asset holds little-endian
 * float32 values: alcohol weights (512), alcohol bias, gambling weights
 * (512), gambling bias.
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
