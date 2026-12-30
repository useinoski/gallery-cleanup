package com.useinoski.gallerycleanup.scan

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.anime.AnimeStyleDetector
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingDetector
import com.useinoski.gallerycleanup.detection.face.FaceCountDetector
import com.useinoski.gallerycleanup.detection.label.ImageLabelCategoryDetector
import com.useinoski.gallerycleanup.detection.music.MusicDetector
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.detection.people.PeopleGenderDetector
import com.useinoski.gallerycleanup.detection.text.TextAmountDetector
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs the on-device detectors (NSFW, faces, labels, alcohol/gambling,
 * anime, and the People filter on any faces found) on one upright,
 * downscaled bitmap.
 * A video is scored from a few sampled frames instead (all but faces), and
 * its sound track goes through the music check ([listen]), as do audio files.
 *
 * The detectors are created once for the scan and reused across its batches.
 * Loading the LiteRT model on every batch would dominate the scan. Each
 * detector locks itself, so two
 * images may call in. They do not run on the main thread. Their own
 * `classify` checks that.
 *
 * One detector throwing does not drop the other scores. A face failure can
 * still leave an NSFW hit, and the other way around. Decode failures
 * propagate. The observer records those with [AnalysisRecords.recordFailures]
 * so the scan continues and the file is not stored as a clean photo.
 *
 * [SecurityException] also propagates. That is access disappearing
 * mid-decode, not a bad file. [close] releases every detector. The scan
 * calls it when the pass ends, fails, or is cancelled. The next pass builds
 * a new classifier. PR #8 frees the Marqo interpreter only from [close].
 */
internal class OnDeviceImageClassifier(
    context: Context,
    private val maxLongSidePx: Int = BitmapDecode.MAX_LONG_SIDE_PX,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val decoder = ContentUriBitmapDecoder(appContext.contentResolver, maxLongSidePx)
    private val videoFrames = ContentUriVideoFrameReader(appContext, maxLongSidePx)
    private val nsfw = MarqoNsfwDetector(appContext)
    private val faces = FaceCountDetector(
        appContext,
        maxLongSidePx = maxLongSidePx,
    )
    private val labels = ImageLabelCategoryDetector(
        appContext,
        maxLongSidePx = maxLongSidePx,
    )
    private val alcoholGambling = AlcoholGamblingDetector(appContext)
    private val gender = PeopleGenderDetector(appContext)
    private val anime = AnimeStyleDetector(appContext)
    private val text = TextAmountDetector(appContext)
    private val music = MusicDetector(appContext)
    private val audioClips = ContentUriAudioClipReader(appContext)

    suspend fun classify(item: MediaItem): ImageSignals {
        if (item.type == MediaType.Video) return classifyVideo(item)
        // ImageDecoder blocks. IO keeps that off the worker's compute dispatcher.
        // The observer's semaphore is held across this call, so two images at most.
        val bitmap = withContext(Dispatchers.IO) { decoder.decode(item.uri) }
        try {
            val animeResult = runDetector("anime", item, bitmap) { anime.classify(bitmap) }
            val nsfwResult = runDetector("nsfw", item, bitmap) { nsfw.classify(bitmap) }
            // Text recognition is the slowest check, so it only runs on anime
            // candidates and possible Nudity/Suggestive hits.
            val textResult = if (FlagPolicy.needsTextCheck(animeResult, nsfwResult)) {
                runDetector("text", item, bitmap) { text.classify(bitmap) }
            } else {
                null
            }
            val faceScan = runStep("faces", item, bitmap) { faces.detect(bitmap) }
            // The People filter only looks at photos that have a face.
            val genderResult = faceScan?.boxes?.takeIf { it.isNotEmpty() }?.let { boxes ->
                runDetector("gender", item, bitmap) { gender.classify(bitmap, boxes) }
            }
            return ImageSignals(
                nsfw = nsfwResult,
                faces = faceScan?.result,
                gender = genderResult,
                labels = runDetector("labels", item, bitmap) { labels.classify(bitmap) },
                alcoholGambling = runDetector("alcoholGambling", item, bitmap) {
                    alcoholGambling.classify(bitmap)
                },
                anime = animeResult,
                text = textResult,
                cameraFolder = FlagPolicy.isCameraFolder(item.path),
                flatShare = flatShare(item, bitmap),
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /**
     * Scores a few frames of a video ([VideoFrames]) and merges them. The
     * face detector is skipped: faces do not flag a video
     * ([FlagPolicy.decideVideo]). Frames are scored one at a time, so a
     * video holds no more memory than a photo.
     */
    private suspend fun classifyVideo(item: MediaItem): ImageSignals {
        val frames = withContext(Dispatchers.IO) { videoFrames.read(item.uri) }
        val scored = ArrayList<ImageSignals>(frames.size)
        try {
            for (frame in frames) {
                scored += ImageSignals(
                    nsfw = runDetector("nsfw", item, frame) { nsfw.classify(frame) },
                    labels = runDetector("labels", item, frame) { labels.classify(frame) },
                    alcoholGambling = runDetector("alcoholGambling", item, frame) {
                        alcoholGambling.classify(frame)
                    },
                    anime = runDetector("anime", item, frame) { anime.classify(frame) },
                )
                frame.recycle()
            }
        } finally {
            for (frame in frames) if (!frame.isRecycled) frame.recycle()
        }
        return VideoFrames.merge(scored).copy(
            cameraFolder = FlagPolicy.isCameraFolder(item.path),
            music = listen(item),
        )
    }

    /**
     * The music check for an audio file or a video's sound track. Null when
     * the sound could not be decoded or the model failed: a video then
     * keeps its frame results, and an audio file keeps the IS_MUSIC guess.
     * A file with no sound track scores as no music, not null.
     */
    suspend fun listen(item: MediaItem): DetectionResult? = try {
        val clips = withContext(Dispatchers.IO) { audioClips.read(item.uri) }
        music.classify(clips)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (revoked: SecurityException) {
        throw revoked
    } catch (failure: Exception) {
        Log.w(TAG, "music check failed for ${item.type} ${item.id}", failure)
        null
    }

    private fun flatShare(item: MediaItem, bitmap: Bitmap): Float? = try {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        FlatColor.share(pixels)
    } catch (error: RuntimeException) {
        Log.w(TAG, "flat colour check failed for ${item.id}", error)
        null
    }

    /** Versions this classifier writes, plus the rule names and [FlagPolicy.NONE]. */
    fun currentModelVersions(): Set<String> =
        pipelineModelVersions(
            detectors = listOf(nsfw, faces, labels, alcoholGambling, anime),
            otherIdentities = listOf(music.id + "|" + music.modelVersion),
        )

    override fun close() {
        // One close() throwing must not skip the others. The Marqo thread
        // is released only from close.
        try {
            nsfw.close()
        } finally {
            try {
                faces.close()
            } finally {
                try {
                    labels.close()
                } finally {
                    try {
                        alcoholGambling.close()
                    } finally {
                        try {
                            anime.close()
                        } finally {
                            try {
                                text.close()
                            } finally {
                                try {
                                    gender.close()
                                } finally {
                                    music.close()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun runDetector(
        name: String,
        item: MediaItem,
        bitmap: Bitmap,
        block: suspend () -> DetectionResult,
    ): DetectionResult? = runStep(name, item, bitmap, block)

    private suspend fun <T : Any> runStep(
        name: String,
        item: MediaItem,
        bitmap: Bitmap,
        block: suspend () -> T,
    ): T? {
        if (bitmap.isRecycled) return null
        return try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (revoked: SecurityException) {
            throw revoked
        } catch (failure: Exception) {
            Log.w(TAG, "detector $name failed for ${item.type} ${item.id}", failure)
            null
        }
    }

    private companion object {
        const val TAG = "GalleryScan"
    }
}
