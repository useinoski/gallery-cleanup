package com.useinoski.gallerycleanup.detection.anime

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure math for the anime-or-real model. No Android types, so JVM tests can run it.
 *
 * The model is deepghs `anime_real_cls`, `mobilenetv3_v1.4_dist`
 * (MobileNetV3-Large, two classes, ONNX SHA-256
 * c02d68cc7f56dbcbcd4f41a10df190385c1f963f22c4eefb8d162869800ed3b0).
 * It was converted with onnx2tf 2.6.9 (`-b 1 -kat input`, float32), so the
 * input stays NCHW and it is fed the same way as the NSFW model:
 * float32 `[1, 3, SIZE, SIZE]`, RGB, `(pixel / 255 - 0.5) / 0.5`.
 *
 * The output is float32 `[1, 2]`, already softmaxed by the network (the
 * reference code in dghs-imgutils reads it as scores directly). Index 0 is
 * anime, index 1 is real, the order in the model's meta.json. On test
 * inputs the LiteRT file matched ONNX Runtime to within 1e-6. The int8
 * and float16 conversions were rejected: int8 gave the same answer for
 * every picture, and the float16 file wants float16 input.
 *
 * Transparent pixels are laid on white first, as the reference code does
 * (`force_background='white'`). A sticker with a clear background would
 * otherwise read as black.
 */
internal object AnimeMath {
    const val INPUT_SIZE = 384
    const val LABEL_ANIME = "anime"
    const val LABEL_REAL = "real"

    val labels: List<String> = listOf(LABEL_ANIME, LABEL_REAL)
    val inputFloats: Int = 3 * INPUT_SIZE * INPUT_SIZE

    private const val MEAN = 0.5f
    private const val STD = 0.5f

    /** One channel of an unpremultiplied ARGB pixel, laid over white. */
    fun overWhite(channel: Int, alpha: Int): Int {
        require(channel in 0..255) { "channel $channel is outside 0..255" }
        require(alpha in 0..255) { "alpha $alpha is outside 0..255" }
        if (alpha == 255) return channel
        return (channel * alpha + 255 * (255 - alpha) + 127) / 255
    }

    fun normalize(channel: Int): Float {
        require(channel in 0..255) { "channel $channel is outside 0..255" }
        return (channel / 255f - MEAN) / STD
    }

    /** [pixels] are Android ARGB ints, row-major, already SIZE x SIZE. [dest] is NCHW RGB. */
    fun writeNchw(pixels: IntArray, dest: FloatArray) {
        val plane = INPUT_SIZE * INPUT_SIZE
        require(pixels.size == plane) { "expected $plane pixels, got ${pixels.size}" }
        require(dest.size == 3 * plane) { "expected ${3 * plane} floats, got ${dest.size}" }
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = (pixel ushr 24) and 0xFF
            dest[index] = normalize(overWhite((pixel shr 16) and 0xFF, alpha))
            dest[plane + index] = normalize(overWhite((pixel shr 8) and 0xFF, alpha))
            dest[2 * plane + index] = normalize(overWhite(pixel and 0xFF, alpha))
        }
    }

    fun pack(nchw: FloatArray, dest: ByteBuffer) {
        require(nchw.size == inputFloats) { "expected $inputFloats floats, got ${nchw.size}" }
        require(dest.capacity() == nchw.size * Float.SIZE_BYTES) {
            "buffer capacity ${dest.capacity()} does not match the input tensor"
        }
        dest.order(ByteOrder.nativeOrder())
        dest.clear()
        dest.asFloatBuffer().put(nchw)
        dest.clear()
    }

    /**
     * Scores keyed by label. The network already applies softmax; this only
     * checks the numbers are probabilities and clamps rounding at the edges.
     */
    fun scores(probabilities: FloatArray): Map<String, Float> {
        require(probabilities.size == labels.size) {
            "expected ${labels.size} outputs, got ${probabilities.size}"
        }
        var sum = 0f
        for (value in probabilities) {
            require(value.isFinite()) { "non-finite output" }
            sum += value
        }
        require(sum in 0.98f..1.02f) { "outputs are not probabilities (sum $sum)" }
        return labels.indices.associate { index ->
            labels[index] to probabilities[index].coerceIn(0f, 1f)
        }
    }
}

internal object AnimeVersions {
    const val ID = "anime-real-cls"
    /**
     * Bump the `preproc` suffix if the resize, the normalization, the label
     * order, or the background fill changes. Do not put the threshold here.
     */
    const val MODEL_VERSION = "deepghs-anime-real-cls-mobilenetv3-v1.4-dist-fp32-preproc1"
    const val ASSET_NAME = "anime_real_mobilenetv3_v1_4_fp32.tflite"
    const val SHA256 = "0b81561b7ad13cdafec0d28a7d008a073e7c6f02a87e91afda1c217122e66b67"
    const val BYTE_SIZE = 16_838_380L
}
