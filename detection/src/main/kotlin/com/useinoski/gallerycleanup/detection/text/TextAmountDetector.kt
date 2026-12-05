package com.useinoski.gallerycleanup.detection.text

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.MediaDetector
import com.useinoski.gallerycleanup.detection.image.capLongSide
import com.useinoski.gallerycleanup.detection.image.requireUsableBitmap
import com.useinoski.gallerycleanup.detection.mlkit.MlKitStartup
import com.useinoski.gallerycleanup.detection.mlkit.awaitResult
import com.useinoski.gallerycleanup.detection.nsfw.checkOffMainThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bundled ML Kit text recognition (Latin script), used only to measure how
 * much text a picture holds ([TextAmount]). The words are not kept, logged,
 * or stored: only the covered area and a letter count leave this class.
 *
 * The scan runs it only on pictures the anime model already flagged, so a
 * chat screenshot or a quote image can be left out of the Anime list.
 */
class TextAmountDetector(
    context: Context,
    private val maxLongSidePx: Int = TextAmount.DEFAULT_MAX_LONG_SIDE_PX,
) : MediaDetector, AutoCloseable {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var client: TextRecognizer? = null
    private var closed = false

    init {
        require(maxLongSidePx > 0) { "maxLongSidePx must be positive" }
    }

    override val id: String = TextAmount.ID
    override val modelVersion: String = TextAmount.version(maxLongSidePx)
    override val inputSizePx: Int = 0

    override suspend fun classify(input: Bitmap): DetectionResult = withContext(Dispatchers.Default) {
        checkOffMainThread()
        requireUsableBitmap(input)
        val scaled = capLongSide(input, maxLongSidePx)
        try {
            val width = scaled.bitmap.width
            val height = scaled.bitmap.height
            val image = InputImage.fromBitmap(scaled.bitmap, 0)
            val text = synchronized(lock) {
                check(!closed) { "detector is closed" }
                client().process(image)
            }.awaitResult()
            val boxes = text.textBlocks.mapNotNull { block ->
                block.boundingBox?.let { box -> TextAmount.Box(box.left, box.top, box.right, box.bottom) }
            }
            DetectionResult(
                scores = TextAmount.scores(boxes, text.text, width, height),
                detectorId = id,
                modelVersion = modelVersion,
            )
        } finally {
            scaled.close()
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            client?.close()
            client = null
        }
    }

    private fun client(): TextRecognizer {
        client?.let { return it }
        MlKitStartup.start(appContext)
        return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { created ->
            client = created
        }
    }
}
