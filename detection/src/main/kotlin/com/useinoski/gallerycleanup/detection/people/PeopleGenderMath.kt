package com.useinoski.gallerycleanup.detection.people

import com.useinoski.gallerycleanup.detection.image.PixelRect
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Versions and asset names for [PeopleGenderDetector].
 *
 * The feature model is the same TinyCLIP ViT-40M/32 file the alcohol check
 * uses (no second model in the APK). One logistic head, trained on face
 * crops from Open Images (see `tools/people-gender/README.md`), turns a
 * face's embedding into the chance that it is a woman or a girl.
 *
 * Bump [MODEL_VERSION] when the head, the crop, or the feature model changes.
 * Cutoffs live in the app's FlagPolicy, not here.
 */
internal object PeopleGenderVersions {
    const val ID = "tahir-people-gender"
    const val MODEL_VERSION = "tinyclip-vit40m32-dynint8-openimages-face-head-v1-crop1.6"

    const val HEAD_ASSET = "people_gender_head.bin"
    const val HEAD_SHA256 = "f737159c34c8d6a7790035638cb9c84e137c3ba4aa867f9717248330c8a5e022"

    const val INPUT_SIZE = 224
    const val FEATURES = 512

    /** The square crop is this many times the face box's longer side, so hair and headscarf are in it. */
    const val CROP_SCALE = 1.6f

    /** Only the largest faces are checked, so a crowd photo does not run the model dozens of times. */
    const val MAX_FACES = 4
}

/** A face box in bitmap pixels, as the face detector found it. */
data class FaceBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * One logistic head over the 512 TinyCLIP features. The asset holds
 * little-endian float32 values: 512 weights, then the bias.
 */
internal class PeopleGenderHead(
    private val weights: FloatArray,
    private val bias: Float,
) {
    init {
        require(weights.size == PeopleGenderVersions.FEATURES)
    }

    /** The chance, 0..1, that this face is a woman or a girl. */
    fun womanScore(features: FloatArray): Float {
        require(features.size == PeopleGenderVersions.FEATURES) {
            "expected ${PeopleGenderVersions.FEATURES} features, got ${features.size}"
        }
        var sum = bias.toDouble()
        for (i in features.indices) sum += features[i].toDouble() * weights[i].toDouble()
        return (1.0 / (1.0 + exp(-sum))).toFloat()
    }

    companion object {
        const val BYTE_SIZE = (PeopleGenderVersions.FEATURES + 1) * Float.SIZE_BYTES

        fun parse(bytes: ByteArray): PeopleGenderHead {
            require(bytes.size == BYTE_SIZE) { "head asset is ${bytes.size} bytes, expected $BYTE_SIZE" }
            val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val weights = FloatArray(PeopleGenderVersions.FEATURES).also { floats.get(it) }
            return PeopleGenderHead(weights, floats.get())
        }
    }
}

internal object PeopleGenderMath {
    /**
     * The square around a face that the head was trained on: centred on the
     * box, [scale] times its longer side, no bigger than the picture, and
     * shifted (not cut) to stay inside it. Same rounding as the training
     * script (`tools/people-gender/feat.py`).
     */
    fun cropRect(width: Int, height: Int, face: FaceBox, scale: Float = PeopleGenderVersions.CROP_SCALE): PixelRect {
        require(width > 0 && height > 0) { "bitmap is empty" }
        val cx = (face.left + face.right) / 2.0
        val cy = (face.top + face.bottom) / 2.0
        val side = min(max(face.width, face.height) * scale.toDouble(), min(width, height).toDouble())
        val s = side.roundToInt().coerceIn(1, min(width, height))
        val left = (cx - s / 2.0).roundToInt().coerceIn(0, width - s)
        val top = (cy - s / 2.0).roundToInt().coerceIn(0, height - s)
        return PixelRect(left = left, top = top, side = s)
    }

    /** The [limit] largest faces by area, largest first. Empty or degenerate boxes are skipped. */
    fun largest(faces: List<FaceBox>, limit: Int = PeopleGenderVersions.MAX_FACES): List<FaceBox> =
        faces.filter { it.width > 0 && it.height > 0 }
            .sortedByDescending { it.width.toLong() * it.height }
            .take(limit)

    /**
     * Scores for one photo from the per-face woman scores: [PeopleGenderDetector.WOMAN] is
     * the highest woman score, [PeopleGenderDetector.MAN] the highest man score
     * (1 minus the woman score). A photo of a man and a woman scores high on
     * both. No faces scores 0 on both.
     */
    fun photoScores(womanScores: List<Float>): Map<String, Float> = linkedMapOf(
        PeopleGenderDetector.WOMAN to (womanScores.maxOrNull() ?: 0f),
        PeopleGenderDetector.MAN to (womanScores.maxOfOrNull { 1f - it } ?: 0f),
        PeopleGenderDetector.FACES_CHECKED to womanScores.size.toFloat(),
    )
}
