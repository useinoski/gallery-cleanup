package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.face.FaceScanVersion
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.model.MediaCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoFramesTest {
    @Test
    fun samplesFiveFramesAcrossTheVideo() {
        assertEquals(
            listOf(1_000_000L, 3_000_000L, 5_000_000L, 7_000_000L, 9_000_000L),
            VideoFrames.sampleTimesUs(durationMs = 10_000),
        )
    }

    @Test
    fun aMissingDurationSamplesTheFirstFrame() {
        assertEquals(listOf(0L), VideoFrames.sampleTimesUs(durationMs = 0))
        assertEquals(listOf(0L), VideoFrames.sampleTimesUs(durationMs = -1))
    }

    @Test
    fun mergeKeepsTheHighestScorePerLabel() {
        val merged = VideoFrames.merge(
            listOf(
                ImageSignals(nsfw = nsfw(0.10f), labels = labels("Alcohol" to 0.80f, "Casino" to 0.10f)),
                ImageSignals(nsfw = nsfw(0.92f), labels = labels("Casino" to 0.30f)),
                ImageSignals(nsfw = null, labels = labels("Alcohol" to 0.20f)),
            ),
        )
        assertEquals(0.92f, merged.nsfw!!.scores.getValue(MarqoNsfwDetector.LABEL_NSFW), 0.0001f)
        assertEquals(0.80f, merged.labels!!.scores.getValue("Alcohol"), 0.0001f)
        assertEquals(0.30f, merged.labels!!.scores.getValue("Casino"), 0.0001f)
        assertEquals("marqo-nsfw-384", merged.nsfw!!.detectorId)
        assertNull(merged.faces)
        assertNull(merged.anime)
    }

    @Test
    fun oneAnimeFrameListsTheVideoUnderAnimeAndVideos() {
        val merged = VideoFrames.merge(
            listOf(
                ImageSignals(nsfw = nsfw(0.05f), labels = labels(), anime = animeResult(0.10f)),
                ImageSignals(nsfw = nsfw(0.05f), labels = labels(), anime = animeResult(0.99f)),
            ),
        )
        assertEquals(0.99f, merged.anime!!.scores.getValue("anime"), 0.0001f)
        assertEquals(setOf(MediaCategory.Anime, MediaCategory.Videos), FlagPolicy.videoCategories(merged))
        assertEquals(ScanCategory.Unflagged, FlagPolicy.decideVideo(merged).category)
    }

    @Test
    fun aDetectorThatFailedOnEveryFrameStaysNull() {
        val merged = VideoFrames.merge(listOf(ImageSignals(labels = labels()), ImageSignals(labels = labels())))
        assertNull(merged.nsfw)
    }

    @Test
    fun facesAloneDoNotFlagAVideo() {
        val signals = ImageSignals(
            nsfw = nsfw(0.10f),
            faces = DetectionResult(mapOf(FaceScanVersion.FACE_COUNT to 4f), "mlkit-face-count", "face-v2"),
            labels = labels(),
        )
        assertEquals(ScanCategory.Unflagged, FlagPolicy.decideVideo(signals).category)
        assertEquals(FlagPolicy.NONE, FlagPolicy.decideVideo(signals).modelVersion)
        assertEquals(emptySet<MediaCategory>(), FlagPolicy.videoCategories(signals))
    }

    @Test
    fun aFlaggedFrameListsTheVideoInItsListAndInVideos() {
        val signals = ImageSignals(nsfw = nsfw(0.80f), labels = labels())
        val decision = FlagPolicy.decideVideo(signals)
        assertEquals(ScanCategory.Video, decision.category)
        assertEquals(0.80f, decision.confidence, 0.0001f)
        assertEquals("marqo-nsfw-384|marqo-v1", decision.modelVersion)
        assertEquals(setOf(MediaCategory.Immodest, MediaCategory.Videos), FlagPolicy.videoCategories(signals))
    }

    private fun nsfw(score: Float) =
        DetectionResult(mapOf(MarqoNsfwDetector.LABEL_NSFW to score), "marqo-nsfw-384", "marqo-v1")

    private fun labels(vararg scores: Pair<String, Float>) =
        DetectionResult(scores.toMap(), "mlkit-image-labels-v1", "labels-v1")
}
