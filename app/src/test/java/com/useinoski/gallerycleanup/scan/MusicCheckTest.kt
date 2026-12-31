package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.AnalysisFailure
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.music.MusicDetector
import com.useinoski.gallerycleanup.detection.music.MusicMath
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.model.InMemoryScanStore
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.prefs.MusicScanStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicCheckTest {
    @Test
    fun aVideoWithMusicAndNothingOnScreenIsListedUnderMusicAndVideos() {
        val signals = cleanFrames().copy(music = music(0.91f))
        val decision = FlagPolicy.decideVideo(signals)
        assertEquals(ScanCategory.Video, decision.category)
        assertEquals(0.91f, decision.confidence, 1e-6f)
        assertEquals(MusicDetector.ID + "|" + MusicDetector.MODEL_VERSION, decision.modelVersion)
        assertEquals(setOf(MediaCategory.Music, MediaCategory.Videos), FlagPolicy.videoCategories(signals))
    }

    @Test
    fun aFrameMatchWinsTheRowAndMusicIsStillAList() {
        val signals = cleanFrames().copy(nsfw = nsfw(FlagPolicy.IMMODEST_NSFW), music = music(0.80f))
        val decision = FlagPolicy.decideVideo(signals)
        assertEquals(ScanCategory.Video, decision.category)
        assertEquals("marqo-nsfw-384|marqo-v1", decision.modelVersion)
        assertEquals(
            setOf(MediaCategory.Immodest, MediaCategory.Music, MediaCategory.Videos),
            FlagPolicy.videoCategories(signals),
        )
    }

    @Test
    fun speechOrAFailedCheckLeavesTheVideoUnlisted() {
        for (signals in listOf(cleanFrames().copy(music = music(0.10f)), cleanFrames())) {
            assertEquals(ScanCategory.Unflagged, FlagPolicy.decideVideo(signals).category)
            assertEquals(FlagPolicy.NONE, FlagPolicy.decideVideo(signals).modelVersion)
            assertEquals(emptySet<MediaCategory>(), FlagPolicy.videoCategories(signals))
        }
    }

    @Test
    fun theCutoffIsInclusive() {
        assertTrue(FlagPolicy.hasMusic(music(FlagPolicy.MUSIC_SHARE_THRESHOLD)))
        assertFalse(FlagPolicy.hasMusic(music(FlagPolicy.MUSIC_SHARE_THRESHOLD - 0.01f)))
        assertFalse(FlagPolicy.hasMusic(null))
    }

    @Test
    fun theModelOverridesIsMusicForAudioFiles() {
        // A recitation in the Music folder: IS_MUSIC said Music, the model heard none.
        assertEquals(
            setOf(MediaCategory.OtherAudio, MediaCategory.OldItems),
            FlagPolicy.audioCategories(music(0.05f), setOf(MediaCategory.Music, MediaCategory.OldItems)),
        )
        // A song forwarded as a voice note.
        assertEquals(
            setOf(MediaCategory.Music),
            FlagPolicy.audioCategories(music(0.95f), setOf(MediaCategory.OtherAudio)),
        )
    }

    @Test
    fun aFileThatCannotBeHeardIsNotMusic() {
        assertEquals(
            setOf(MediaCategory.OtherAudio, MediaCategory.OldItems),
            FlagPolicy.audioCategories(null, setOf(MediaCategory.Music, MediaCategory.OldItems)),
        )
    }

    @Test
    fun shortFilesAreHeardWholeAndLongOnesInEightClips() {
        assertEquals(listOf(AudioClips.Clip(0L, 12_000_000L)), AudioClips.plan(12_000_000L))
        assertEquals(listOf(AudioClips.Clip(0L, AudioClips.WHOLE_FILE_LIMIT_US)), AudioClips.plan(0L))
        val hour = 3_600_000_000L
        val clips = AudioClips.plan(hour)
        assertEquals(8, clips.size)
        assertTrue(clips.all { clip -> clip.lengthUs == AudioClips.CLIP_US })
        assertTrue(clips.all { clip -> clip.startUs >= 0 && clip.startUs + clip.lengthUs <= hour })
        assertEquals(clips.sortedBy { clip -> clip.startUs }, clips)
        // Just over the limit: clips stay inside the file.
        val short = AudioClips.plan(31_000_000L)
        assertTrue(short.all { clip -> clip.startUs + clip.lengthUs <= 31_000_000L })
    }

    @Test
    fun theGrowableBufferKeepsEverySampleInOrder() {
        val buffer = GrowableFloats()
        repeat(5) { round -> buffer.add(FloatArray(10_000) { round.toFloat() }) }
        val all = buffer.toArray()
        assertEquals(50_000, all.size)
        assertEquals(4f, all.last(), 0f)
        buffer.clear()
        assertEquals(0, buffer.toArray().size)
    }

    @Test
    fun videosAreHeardOnceAfterTheMusicCheckArrives() = runTest {
        val store = MemoryMusicStore(scored = null)
        val rescan = VideoMusicRescan(store, scanVideos = true)
        assertTrue(rescan.needed)
        val runs = InMemoryScanStore()
        runs.saveRun(runs.readRun().copy(phase = ScanPhase.Completed))
        rescan.afterRescan(runs)
        assertEquals(VideoMusicRescan.CURRENT, store.scored)
        assertFalse(VideoMusicRescan(store, scanVideos = true).needed)
    }

    @Test
    fun theRescanAddsEveryVideoOnceAndNoPhotos() = runTest {
        val photo = MediaKey(MediaType.Image, 1)
        val video = MediaKey(MediaType.Video, 2)
        val failedVideo = MediaKey(MediaType.Video, 3)
        // Only the failed video is due anyway; with no video version current, everything is.
        val base = FakeRecords { versions ->
            if (FlagPolicy.NONE in versions) listOf(failedVideo) else listOf(photo, video, failedVideo)
        }
        val current = setOf(FlagPolicy.AUDIO_RULE, FlagPolicy.NONE)

        val due = VideoMusicRescan(MemoryMusicStore(null), scanVideos = true).records(base)
        assertEquals(listOf(failedVideo, video), due.keysNeedingRescan(current))

        val heard = VideoMusicRescan(MemoryMusicStore(VideoMusicRescan.CURRENT), scanVideos = true).records(base)
        assertEquals(listOf(failedVideo), heard.keysNeedingRescan(current))
        val off = VideoMusicRescan(MemoryMusicStore(null), scanVideos = false).records(base)
        assertEquals(listOf(failedVideo), off.keysNeedingRescan(current))
    }

    @Test
    fun aFullRescanIsNotFollowedByASecondListen() = runTest {
        val store = MemoryMusicStore(scored = null)
        val rescan = VideoMusicRescan(store, scanVideos = true, walkCoversLibrary = true)
        val base = FakeRecords { versions ->
            if (FlagPolicy.NONE in versions) emptyList() else listOf(MediaKey(MediaType.Video, 2))
        }
        assertEquals(
            emptyList<MediaKey>(),
            rescan.records(base).keysNeedingRescan(setOf(FlagPolicy.AUDIO_RULE, FlagPolicy.NONE)),
        )
        val runs = InMemoryScanStore()
        runs.saveRun(runs.readRun().copy(phase = ScanPhase.Completed))
        rescan.afterRescan(runs)
        assertEquals(VideoMusicRescan.CURRENT, store.scored)
    }

    @Test
    fun withVideosOffOrAnUnfinishedPassNothingIsRecorded() = runTest {
        val off = MemoryMusicStore(scored = null)
        val skipped = VideoMusicRescan(off, scanVideos = false)
        assertFalse(skipped.needed)
        val done = InMemoryScanStore()
        done.saveRun(done.readRun().copy(phase = ScanPhase.Completed))
        skipped.afterRescan(done)
        assertNull(off.scored)

        val cancelled = MemoryMusicStore(scored = null)
        val runs = InMemoryScanStore()
        runs.saveRun(runs.readRun().copy(phase = ScanPhase.Cancelled))
        VideoMusicRescan(cancelled, scanVideos = true).afterRescan(runs)
        assertNull(cancelled.scored)
    }

    @Test
    fun aVideoListedForMusicKeepsAVersionTheNormalRescanCallsCurrent() {
        val versions = pipelineModelVersions(
            detectors = emptyList(),
            otherIdentities = listOf(MusicDetector.ID + "|" + MusicDetector.MODEL_VERSION),
        )
        assertTrue(FlagPolicy.decideVideo(cleanFrames().copy(music = music(0.9f))).modelVersion in versions)
    }

    /** Only the rescan query is used here. */
    private class FakeRecords(private val due: (Collection<String>) -> List<MediaKey>) : AnalysisRecords {
        override suspend fun keysNeedingRescan(currentModelVersions: Collection<String>) = due(currentModelVersions)
        override suspend fun trashedKeys(keys: Collection<MediaKey>) = emptySet<MediaKey>()
        override suspend fun restoreTrashed(keys: Collection<MediaKey>) = Unit
        override suspend fun keptKeys() = emptySet<MediaKey>()
        override suspend fun upsert(results: List<ScanResult>) = Unit
        override suspend fun replaceCategories(key: MediaKey, categories: Set<MediaCategory>) = Unit
        override suspend fun addCategories(key: MediaKey, categories: Set<MediaCategory>) = Unit
        override suspend fun recordFailures(failures: List<AnalysisFailure>) = Unit
    }

    private class MemoryMusicStore(var scored: String?) : MusicScanStore {
        override fun scoredMusicModel(): String? = scored
        override fun markMusicModelScored(model: String) {
            scored = model
        }
    }

    private fun cleanFrames() = ImageSignals(nsfw = nsfw(0.05f), labels = labels())

    private fun music(score: Float) = DetectionResult(
        scores = mapOf(MusicMath.MUSIC to score, MusicMath.MUSIC_SHARE to score, MusicMath.WINDOWS to 32f),
        detectorId = MusicDetector.ID,
        modelVersion = MusicDetector.MODEL_VERSION,
    )

    private fun nsfw(score: Float) = DetectionResult(
        scores = mapOf(MarqoNsfwDetector.LABEL_NSFW to score),
        detectorId = "marqo-nsfw-384",
        modelVersion = "marqo-v1",
    )

    private fun labels() = DetectionResult(
        scores = emptyMap(),
        detectorId = "mlkit-image-labels",
        modelVersion = "labels-v1",
    )
}
