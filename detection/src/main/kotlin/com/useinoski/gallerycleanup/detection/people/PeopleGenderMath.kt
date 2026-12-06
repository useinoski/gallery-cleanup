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
 * uses (no second model in the APK). Two logistic heads, trained on crops
 * from Open Images (see `tools/people-gender/README.md`), turn a crop's
 * embedding into the chance that it is a real human face (ML Kit also finds
 * "faces" in flowers and patterns) and the chance that the face is a woman
 * or a girl.
 *
 * Bump [MODEL_VERSION] when a head, the crop, [FACE_CUTOFF], or the feature
 * model changes. The woman/man cutoffs live in the app's FlagPolicy.
 */
internal object PeopleGenderVersions {
    const val ID = "tahir-people-gender"
    const val MODEL_VERSION = "tinyclip-vit40m32-dynint8-openimages-heads-v2-face0.5-crop1.6"

    const val HEADS_ASSET = "people_heads.bin"
    const val HEADS_SHA256 = "dc465104276c62f07c4845f7b6a5942a84c376450e2dcbc47db93e17f890ccf9"

    const val INPUT_SIZE = 224
    const val FEATURES = 512

    /**
     * A crop must score at least this on the face head to count as a person.
     * On held-out crops it kept 99.4% of real faces and let through 0.2% of
     * flower, animal, food, and toy crops (none of the flowers).
     */
    const val FACE_CUTOFF = 0.5f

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

/** One face crop's two scores, each 0..1. */
internal data class FaceScores(val face: Float, val woman: Float)

/**
 * Two logistic heads over the 512 TinyCLIP features. The asset holds
 * little-endian float32 values: face weights (512), face bias, woman
 * weights (512), woman bias.
 */
internal class PeopleHeads(
    private val faceWeights: FloatArray,
    private val faceBias: Float,
    private val womanWeights: FloatArray,
    private val womanBias: Float,
) {
    init {
        require(faceWeights.size == PeopleGenderVersions.FEATURES)
        require(womanWeights.size == PeopleGenderVersions.FEATURES)
    }

    fun scores(features: FloatArray): FaceScores {
        require(features.size == PeopleGenderVersions.FEATURES) {
            "expected ${PeopleGenderVersions.FEATURES} features, got ${features.size}"
        }
        return FaceScores(
            face = logistic(features, faceWeights, faceBias),
            woman = logistic(features, womanWeights, womanBias),
        )
    }

    companion object {
        const val BYTE_SIZE = (PeopleGenderVersions.FEATURES + 1) * 2 * Float.SIZE_BYTES

        fun parse(bytes: ByteArray): PeopleHeads {
            require(bytes.size == BYTE_SIZE) { "heads asset is ${bytes.size} bytes, expected $BYTE_SIZE" }
            val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val n = PeopleGenderVersions.FEATURES
            val face = FloatArray(n).also { floats.get(it) }
            val faceBias = floats.get()
            val woman = FloatArray(n).also { floats.get(it) }
            return PeopleHeads(face, faceBias, woman, floats.get())
        }
    }
}

private fun logistic(features: FloatArray, weights: FloatArray, bias: Float): Float {
    var sum = bias.toDouble()
    for (i in features.indices) sum += features[i].toDouble() * weights[i].toDouble()
    return (1.0 / (1.0 + exp(-sum))).toFloat()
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
     * Scores for one photo from its checked faces. Crops below
     * [PeopleGenderVersions.FACE_CUTOFF] on the face head are not people and
     * are dropped. Of the rest, [PeopleGenderDetector.WOMAN] is the highest
     * woman score and [PeopleGenderDetector.MAN] the highest man score (1
     * minus the woman score), so a photo of a man and a woman scores high on
     * both. [PeopleGenderDetector.REAL_FACES] counts the faces kept. No real
     * face scores 0 on both.
     */
    fun photoScores(faces: List<FaceScores>): Map<String, Float> {
        val real = faces.filter { it.face >= PeopleGenderVersions.FACE_CUTOFF }
        return linkedMapOf(
            PeopleGenderDetector.WOMAN to (real.maxOfOrNull { it.woman } ?: 0f),
            PeopleGenderDetector.MAN to (real.maxOfOrNull { 1f - it.woman } ?: 0f),
            PeopleGenderDetector.FACES_CHECKED to faces.size.toFloat(),
            PeopleGenderDetector.REAL_FACES to real.size.toFloat(),
        )
    }
}
