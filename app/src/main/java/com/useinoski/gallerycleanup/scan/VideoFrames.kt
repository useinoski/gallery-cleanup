package com.useinoski.gallerycleanup.scan

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import com.useinoski.gallerycleanup.detection.DetectionResult
import kotlin.math.max

/**
 * Samples a few still frames from a video so the photo detectors can score it.
 *
 * Only pictures are checked here. The sound track is not read; a later
 * music check can add its own signal next to these.
 */
internal object VideoFrames {
    /** Where to sample, as fractions of the duration. Skips the very start and end. */
    val POSITIONS: List<Double> = listOf(0.1, 0.3, 0.5, 0.7, 0.9)

    /** Frame times in microseconds. A missing or zero duration samples the first frame only. */
    fun sampleTimesUs(durationMs: Long, positions: List<Double> = POSITIONS): List<Long> {
        if (durationMs <= 0L) return listOf(0L)
        return positions.map { fraction -> (durationMs * fraction * 1_000).toLong() }.distinct()
    }

    /**
     * One [ImageSignals] for the whole video: for each detector, the highest
     * score each label reached on any frame. A detector that failed on every
     * frame stays null, which the observer treats as a detector failure.
     */
    fun merge(frames: List<ImageSignals>): ImageSignals = ImageSignals(
        nsfw = mergeResults(frames.mapNotNull { it.nsfw }),
        faces = mergeResults(frames.mapNotNull { it.faces }),
        labels = mergeResults(frames.mapNotNull { it.labels }),
        alcoholGambling = mergeResults(frames.mapNotNull { it.alcoholGambling }),
        anime = mergeResults(frames.mapNotNull { it.anime }),
    )

    private fun mergeResults(results: List<DetectionResult>): DetectionResult? {
        val first = results.firstOrNull() ?: return null
        val scores = HashMap<String, Float>()
        for (result in results) {
            for ((label, score) in result.scores) {
                scores[label] = max(scores[label] ?: score, score)
            }
        }
        return first.copy(scores = scores)
    }
}

/**
 * Reads frames with [MediaMetadataRetriever], already scaled so the long
 * side is at most [maxLongSidePx]. Blocking: call it off the main thread.
 * A frame the codec cannot produce is skipped. No frames at all throws, so
 * the observer records the video as failed rather than clean.
 */
internal class ContentUriVideoFrameReader(
    context: Context,
    private val maxLongSidePx: Int = BitmapDecode.MAX_LONG_SIDE_PX,
) {
    private val appContext = context.applicationContext

    fun read(uri: String): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(appContext, uri.toUri())
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val frames = ArrayList<Bitmap>()
            for (timeUs in VideoFrames.sampleTimesUs(durationMs)) {
                // A square box: the frame keeps its aspect ratio and rotation
                // and fits inside, so the long side is at most maxLongSidePx.
                val frame = retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxLongSidePx,
                    maxLongSidePx,
                ) ?: continue
                frames += BitmapDecode.shrinkIfStillTooBig(frame.toSoftware(), maxLongSidePx)
            }
            check(frames.isNotEmpty()) { "no frames could be read" }
            return frames
        } finally {
            retriever.release()
        }
    }

    private fun Bitmap.toSoftware(): Bitmap {
        if (config != Bitmap.Config.HARDWARE) return this
        val copy = copy(Bitmap.Config.ARGB_8888, false)
        recycle()
        return copy
    }
}
