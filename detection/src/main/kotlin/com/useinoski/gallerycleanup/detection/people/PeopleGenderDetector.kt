package com.useinoski.gallerycleanup.detection.people

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingMath
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingVersions
import com.useinoski.gallerycleanup.detection.image.requireUsableBitmap
import com.useinoski.gallerycleanup.detection.nsfw.checkOffMainThread
import com.useinoski.gallerycleanup.detection.nsfw.defaultCpuThreads
import com.useinoski.gallerycleanup.detection.nsfw.loadModelBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter

/**
 * Whether the faces in a photo look like women or men, for the People
 * filter in Settings.
 *
 * It does not find faces itself. The caller passes the boxes the face
 * detector found ([com.useinoski.gallerycleanup.detection.face.FaceCountDetector.detect]).
 * For each of the [PeopleGenderVersions.MAX_FACES] largest faces it crops a
 * square around the face ([PeopleGenderMath.cropRect]), squashes it to
 * 224 x 224, runs the TinyCLIP image model (the same file the alcohol check
 * uses), and applies two logistic heads: is this a real face (ML Kit also
 * finds "faces" in flowers), and is it a woman. Nothing leaves the phone, and the
 * app does not try to tell who the person is.
 *
 * [classify] returns [WOMAN] and [MAN] scores in 0..1 (the most woman-like
 * and the most man-like real face), [FACES_CHECKED], and [REAL_FACES]
 * ([PeopleGenderMath.photoScores]). It does not apply a
 * cutoff. With no faces it does not run the model and scores 0.
 */
class PeopleGenderDetector(
    context: Context,
    private val cpuThreads: Int = defaultCpuThreads(),
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var interpreter: Interpreter? = null
    private var heads: PeopleHeads? = null
    private var closed = false
    private val size = PeopleGenderVersions.INPUT_SIZE
    private val input = ByteBuffer.allocateDirect(size * size * 3 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(PeopleGenderVersions.FEATURES) }
    private val pixels = IntArray(size * size)

    val id: String = PeopleGenderVersions.ID
    val modelVersion: String = PeopleGenderVersions.MODEL_VERSION

    suspend fun classify(photo: Bitmap, faces: List<FaceBox>): DetectionResult = withContext(Dispatchers.Default) {
        checkOffMainThread()
        requireUsableBitmap(photo)
        val picked = PeopleGenderMath.largest(faces)
        val faceScores = ArrayList<FaceScores>(picked.size)
        for (face in picked) {
            val crop = cropFace(photo, face)
            try {
                faceScores += synchronized(lock) {
                    check(!closed) { "detector is closed" }
                    val runtime = interpreter()
                    crop.getPixels(pixels, 0, size, 0, 0, size, size)
                    AlcoholGamblingMath.packRgb(pixels, this@PeopleGenderDetector.input)
                    runtime.run(this@PeopleGenderDetector.input, output)
                    checkNotNull(heads).scores(output[0])
                }
            } finally {
                crop.recycle()
            }
        }
        DetectionResult(
            scores = PeopleGenderMath.photoScores(faceScores),
            detectorId = id,
            modelVersion = modelVersion,
        )
    }

    /** The face square, drawn straight into a 224 x 224 bitmap with bilinear filtering. */
    @SuppressLint("UseKtx")
    private fun cropFace(photo: Bitmap, face: FaceBox): Bitmap {
        val square = PeopleGenderMath.cropRect(photo.width, photo.height, face)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            photo,
            Rect(square.left, square.top, square.left + square.side, square.top + square.side),
            Rect(0, 0, size, size),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        return out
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
        heads = PeopleHeads.parse(
            appContext.assets.open(PeopleGenderVersions.HEADS_ASSET).use { it.readBytes() },
        )
        val options = Interpreter.Options()
            .setNumThreads(cpuThreads.coerceIn(1, 8))
            .setUseXNNPACK(true)
        // The same TinyCLIP file as the alcohol check; its shape checks live there.
        return Interpreter(loadModelBuffer(appContext, AlcoholGamblingVersions.MODEL_ASSET), options).also {
            interpreter = it
        }
    }

    companion object {
        const val WOMAN: String = "woman"
        const val MAN: String = "man"
        const val FACES_CHECKED: String = "faces_checked"
        const val REAL_FACES: String = "real_faces"
    }
}
