package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.label.LabelCategories
import com.useinoski.gallerycleanup.detection.music.MusicDetector
import com.useinoski.gallerycleanup.detection.music.MusicMath
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.media.AudioFacts
import com.useinoski.gallerycleanup.media.AudioFactsSource
import com.useinoski.gallerycleanup.media.category.standardCategoryRules
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.settings.NudityStrictness
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DetectionBatchCategoriesTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-26T12:00:00Z"), ZoneOffset.UTC)
    private val analysis = FakeAnalysisRecords()

    @Test
    fun failedRescanPreservesStoredCategories() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)
        val previous = setOf(MediaCategory.Sensitive)
        analysis.categoriesByKey[key] = previous

        observer { error("decode failed") }.onBatch(listOf(item))

        assertEquals(key, analysis.failureBatches.single().single().key)
        assertEquals(previous, analysis.categoriesByKey[key])
        assertTrue(analysis.categoryReplacements.isEmpty())
    }

    @Test
    fun theObserverUsesThePassNudityCutoffs() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)

        observer { signals(nsfw = 0.55f) }.onBatch(listOf(item))
        assertEquals(emptySet<MediaCategory>(), analysis.categoriesByKey[key])

        val strict = FlagPolicy.thresholds(NudityStrictness.Strict)
        observer(nudity = strict) { signals(nsfw = 0.55f) }.onBatch(listOf(item))
        assertEquals(setOf(MediaCategory.Immodest), analysis.categoriesByKey[key])
        assertEquals(ScanCategory.Immodest, analysis.upserted.last().category)
    }

    @Test
    fun cleanRescanClearsStoredCategories() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)
        analysis.categoriesByKey[key] = setOf(MediaCategory.Sensitive)

        observer { signals() }.onBatch(listOf(item))

        assertEquals(key to emptySet<MediaCategory>(), analysis.categoryReplacements.single())
        assertEquals(emptySet<MediaCategory>(), analysis.categoriesByKey[key])
    }

    @Test
    fun combinesDetectorAndMetadataMatches() = runTest {
        val item = recentItem(1).copy(
            path = "Pictures/Screenshots/IMG_1.jpg",
            dateAdded = Instant.parse("2025-11-26T12:00:00Z").epochSecond,
        )
        val key = MediaKey(item.type, item.id)
        val expected = setOf(MediaCategory.People, MediaCategory.OldItems)

        observer { signals(faces = 2f) }.onBatch(listOf(item))

        assertEquals(key to expected, analysis.categoryReplacements.single())
        assertEquals(expected, analysis.categoriesByKey[key])
    }

    @Test
    fun plainScreenshotIsUnflagged() = runTest {
        val screenshot = recentItem(1).copy(path = "Pictures/Screenshots/Screenshot_1.png")
        assertUnflagged(screenshot, signals())
    }

    @Test
    fun plainChatImageIsUnflagged() = runTest {
        val chatImage = recentItem(1).copy(path = "WhatsApp/Media/WhatsApp Images/IMG_1.jpg")
        assertUnflagged(chatImage, signals())
    }

    @Test
    fun nsfwScreenshotAndChatImageLandOnlyInSensitive() = runTest {
        val items = listOf(
            recentItem(1).copy(path = "Pictures/Screenshots/Screenshot_1.png"),
            recentItem(2).copy(path = "WhatsApp/Media/WhatsApp Images/IMG_2.jpg"),
        )

        observer { signals(nsfw = 0.90f) }.onBatch(items)

        assertEquals(
            items.associate { item -> MediaKey(item.type, item.id) to setOf(MediaCategory.Sensitive) },
            analysis.categoriesByKey,
        )
        assertEquals(List(items.size) { ScanCategory.Sensitive }, analysis.upserted.map { it.category })
    }

    @Test
    fun memeLabelAloneIsUnflagged() = runTest {
        assertUnflagged(recentItem(1), signals(meme = 0.99f))
    }

    @Test
    fun eachNsfwScoreStoresOnlyItsMatchingCategoryId() = runTest {
        val scores = mapOf(1L to 0.90f, 2L to 0.80f, 3L to 0.20f)
        observer { signals(nsfw = scores.getValue(it.id)) }
            .onBatch(scores.keys.map { recentItem(it) })

        val ids = analysis.categoriesByKey.mapValues { (_, categories) ->
            categories.map { it.id }.toSet()
        }
        assertEquals(
            mapOf(
                MediaKey(MediaType.Image, 1) to setOf("sensitive"),
                MediaKey(MediaType.Image, 2) to setOf("immodest"),
                MediaKey(MediaType.Image, 3) to emptySet<String>(),
            ),
            ids,
        )
    }

    @Test
    fun accessRevokedDiscardsCategoriesFromTheWholeBatch() = runTest {
        val first = recentItem(1)
        val blocked = recentItem(2)
        val revoked = SecurityException("access revoked")
        val observer = observer {
            if (it.id == blocked.id) throw revoked
            signals(nsfw = 0.90f)
        }

        val failure = try {
            observer.onBatch(listOf(first, blocked))
            null
        } catch (failure: SecurityException) {
            failure
        }

        assertSame(revoked, failure)
        assertTrue(analysis.upserted.isEmpty())
        assertTrue(analysis.categoryReplacements.isEmpty())
    }

    @Test
    fun anAnimePictureIsListedUnderAnimeAndItsRowStaysUnflagged() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)

        observer { signals(anime = 0.97f) }.onBatch(listOf(item))

        assertEquals(setOf(MediaCategory.Anime), analysis.categoriesByKey[key])
        assertEquals(ScanCategory.Unflagged, analysis.upserted.single().category)
    }

    @Test
    fun aMissingAnimeScorePreservesCategories() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)
        val previous = setOf(MediaCategory.Anime)
        analysis.categoriesByKey[key] = previous

        observer { signals().copy(anime = null) }.onBatch(listOf(item))

        assertEquals(previous, analysis.categoriesByKey[key])
        assertTrue(analysis.categoryReplacements.isEmpty())
    }

    @Test
    fun aMissingDetectorPreservesCategoriesAndStillWritesTheReviewRow() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)
        val previous = setOf(MediaCategory.Sensitive)
        analysis.categoriesByKey[key] = previous

        observer { signals(faces = 2f).copy(nsfw = null) }.onBatch(listOf(item))

        val row = analysis.upserted.single()
        assertEquals(key, row.key)
        assertEquals(ScanCategory.People, row.category)
        assertEquals(FlagPolicy.INCOMPLETE, row.modelVersion)
        assertEquals(previous + MediaCategory.People, analysis.categoriesByKey[key])
        assertTrue(analysis.categoryReplacements.isEmpty())
    }

    @Test
    fun cleanVideoIsNotListedAndAudioWithNoFlagsIsOtherAudio() = runTest {
        val video = recentItem(1, MediaType.Video)
        val audio = recentItem(1, MediaType.Audio)
        val expected = mapOf(
            MediaKey(video.type, video.id) to emptySet<MediaCategory>(),
            MediaKey(audio.type, audio.id) to setOf(MediaCategory.OtherAudio),
        )

        observer { signals() }.onBatch(listOf(video, audio))

        assertEquals(expected, analysis.categoriesByKey)
        assertEquals(expected, analysis.categoryReplacements.toMap())
        assertEquals(2, analysis.categoryReplacements.size)
    }

    @Test
    fun audioNothingListenedToIsOtherAudioWhateverItsFlagsSay() = runTest {
        val song = recentAudio(1, "Music/Album/", "01 Track.mp3", "audio/mpeg")
        val voiceNote = recentAudio(
            2,
            "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202648/",
            "PTT-20261126-WA0001.opus",
            "audio/ogg",
        )
        val memo = recentAudio(3, "Recordings/Voice Recorder/", "Voice 001.m4a", "audio/mp4")
        val ringtone = recentAudio(4, "Ringtones/", "Bell.ogg", "audio/ogg")
        val video = recentItem(5, MediaType.Video)
        val lookups = mutableListOf<Set<Long>>()
        val facts = AudioFactsSource { ids ->
            lookups += ids.toSet()
            mapOf(
                1L to AudioFacts(isMusic = true, isRecording = false),
                // Indexed as music by the phone, but it is a voice note.
                2L to AudioFacts(isMusic = true, isRecording = false),
                3L to AudioFacts(isMusic = false, isRecording = true),
                4L to AudioFacts(isMusic = false, isRecording = false),
            )
        }

        observer(audioFacts = facts) { signals(nsfw = 0.90f) }
            .onBatch(listOf(song, voiceNote, memo, ringtone, video))

        assertEquals(listOf(setOf(1L, 2L, 3L, 4L)), lookups)
        assertEquals(setOf(MediaCategory.OtherAudio), analysis.categoriesByKey[MediaKey(MediaType.Audio, 1)])
        assertEquals(setOf(MediaCategory.OtherAudio), analysis.categoriesByKey[MediaKey(MediaType.Audio, 2)])
        assertEquals(setOf(MediaCategory.OtherAudio), analysis.categoriesByKey[MediaKey(MediaType.Audio, 3)])
        assertEquals(setOf(MediaCategory.OtherAudio), analysis.categoriesByKey[MediaKey(MediaType.Audio, 4)])
        assertEquals(
            setOf(MediaCategory.Sensitive, MediaCategory.Videos),
            analysis.categoriesByKey[MediaKey(MediaType.Video, 5)],
        )
        analysis.upserted.filter { it.mediaType == MediaType.Audio }.forEach { row ->
            assertEquals(ScanCategory.Audio, row.category)
            assertEquals(FlagPolicy.AUDIO_RULE, row.modelVersion)
        }
    }

    @Test
    fun theMusicModelDecidesMusicForAudioFilesAndAFailureIsNotMusic() = runTest {
        // IS_MUSIC set, but the model hears recitation: not music.
        val recitation = recentAudio(1, "Music/Quran/", "001 Al-Fatiha.mp3", "audio/mpeg")
        // A song forwarded as a voice note: music.
        val forwarded = recentAudio(
            2,
            "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202648/",
            "PTT-20261126-WA0002.opus",
            "audio/ogg",
        )
        // The phone cannot decode it: IS_MUSIC does not make it music.
        val undecoded = recentAudio(3, "Music/", "song.rm", "audio/x-pn-realaudio")
        val facts = AudioFactsSource { ids -> ids.associateWith { AudioFacts(isMusic = true, isRecording = false) } }
        val heard = mapOf(1L to 0.05f, 2L to 0.95f)
        val listened = mutableListOf<Long>()

        DetectionBatchObserver(
            results = analysis,
            parallelism = 1,
            categoryRule = standardCategoryRules(clock),
            audioFacts = facts,
            classifyAudio = { item ->
                listened += item.id
                heard[item.id]?.let { score ->
                    DetectionResult(mapOf(MusicMath.MUSIC_SHARE to score), MusicDetector.ID, MusicDetector.MODEL_VERSION)
                }
            },
            classifyImage = { error("audio is not decoded as a picture") },
        ).onBatch(listOf(recitation, forwarded, undecoded))

        assertEquals(listOf(1L, 2L, 3L), listened.sorted())
        assertEquals(setOf(MediaCategory.OtherAudio), analysis.categoriesByKey[MediaKey(MediaType.Audio, 1)])
        assertEquals(setOf(MediaCategory.Music), analysis.categoriesByKey[MediaKey(MediaType.Audio, 2)])
        assertEquals(setOf(MediaCategory.OtherAudio), analysis.categoriesByKey[MediaKey(MediaType.Audio, 3)])
        analysis.upserted.forEach { row -> assertEquals(FlagPolicy.AUDIO_RULE, row.modelVersion) }
    }

    @Test
    fun aVideoIsListedOnlyWhenAFrameIsFlaggedAndFacesDoNotCount() = runTest {
        val nude = recentItem(1, MediaType.Video)
        val immodest = recentItem(2, MediaType.Video)
        val person = recentItem(3, MediaType.Video)
        val clean = recentItem(4, MediaType.Video)
        val byId = mapOf(
            1L to signals(nsfw = 0.90f, faces = 1f),
            2L to signals(nsfw = 0.80f),
            3L to signals(faces = 3f),
            4L to signals(),
        )

        observer { byId.getValue(it.id) }.onBatch(listOf(nude, immodest, person, clean))

        assertEquals(
            mapOf(
                MediaKey(MediaType.Video, 1) to setOf(MediaCategory.Sensitive, MediaCategory.Videos),
                MediaKey(MediaType.Video, 2) to setOf(MediaCategory.Immodest, MediaCategory.Videos),
                MediaKey(MediaType.Video, 3) to emptySet<MediaCategory>(),
                MediaKey(MediaType.Video, 4) to emptySet<MediaCategory>(),
            ),
            analysis.categoriesByKey,
        )
        val rows = analysis.upserted.associateBy { it.mediaStoreId }
        assertEquals(ScanCategory.Video, rows.getValue(1).category)
        assertEquals("marqo-nsfw-384|marqo-v1", rows.getValue(1).modelVersion)
        assertEquals(0.90f, rows.getValue(1).confidence, 0.0001f)
        assertEquals(ScanCategory.Video, rows.getValue(2).category)
        for (id in listOf(3L, 4L)) {
            assertEquals(ScanCategory.Unflagged, rows.getValue(id).category)
            assertEquals(FlagPolicy.NONE, rows.getValue(id).modelVersion)
        }
    }

    @Test
    fun anAnimeVideoIsListedUnderAnimeAndVideosAndAMissingAnimeScoreKeepsItsLists() = runTest {
        val cartoon = recentItem(1, MediaType.Video)
        val failed = recentItem(2, MediaType.Video)
        val failedKey = MediaKey(failed.type, failed.id)
        analysis.categoriesByKey[failedKey] = setOf(MediaCategory.Anime, MediaCategory.Videos)

        observer { item -> if (item.id == 1L) signals(anime = 0.97f) else signals().copy(anime = null) }
            .onBatch(listOf(cartoon, failed))

        assertEquals(
            setOf(MediaCategory.Anime, MediaCategory.Videos),
            analysis.categoriesByKey[MediaKey(cartoon.type, cartoon.id)],
        )
        assertEquals(setOf(MediaCategory.Anime, MediaCategory.Videos), analysis.categoriesByKey[failedKey])
        assertEquals(1, analysis.categoryReplacements.size)
    }

    @Test
    fun withVideoScanningOffAVideoIsNotDecodedAndKeepsItsLists() = runTest {
        val video = recentItem(1, MediaType.Video)
        val photo = recentItem(2)
        val key = MediaKey(video.type, video.id)
        analysis.categoriesByKey[key] = setOf(MediaCategory.Sensitive, MediaCategory.Videos)
        val decoded = mutableListOf<MediaType>()

        observer(scanVideos = false) { item ->
            decoded += item.type
            signals(nsfw = 0.90f)
        }.onBatch(listOf(video, photo))

        assertEquals(listOf(MediaType.Image), decoded)
        val row = analysis.upserted.single { it.key == key }
        assertEquals(ScanCategory.Unflagged, row.category)
        assertEquals(FlagPolicy.VIDEO_SKIPPED, row.modelVersion)
        assertEquals(setOf(MediaCategory.Sensitive, MediaCategory.Videos), analysis.categoriesByKey[key])
        // Never current, so the next scan with videos on scores it.
        assertEquals(listOf(key), analysis.keysNeedingRescan(TEST_MODEL_VERSIONS))
    }

    @Test
    fun aVideoWithAFailedDetectorKeepsItsCategories() = runTest {
        val video = recentItem(1, MediaType.Video)
        val key = MediaKey(video.type, video.id)
        analysis.categoriesByKey[key] = setOf(MediaCategory.Videos)

        observer { signals().copy(labels = null) }.onBatch(listOf(video))

        assertEquals(setOf(MediaCategory.Videos), analysis.categoriesByKey[key])
        assertTrue(analysis.categoryReplacements.isEmpty())
    }

    @Test
    fun aPageWithNoAudioDoesNotLookUpAudioFlags() = runTest {
        val facts = AudioFactsSource { error("no audio in this page") }

        observer(audioFacts = facts) { signals() }
            .onBatch(listOf(recentItem(1), recentItem(2, MediaType.Video)))

        assertEquals(2, analysis.upserted.size)
        assertTrue(analysis.failureBatches.isEmpty())
    }

    @Test
    fun aFailedAudioLookupRecordsTheAudioAsFailedAndKeepsTheRest() = runTest {
        val audio = recentAudio(1, "Music/", "song.mp3", "audio/mpeg")
        val video = recentItem(2, MediaType.Video)
        val key = MediaKey(audio.type, audio.id)
        analysis.categoriesByKey[key] = setOf(MediaCategory.Music)
        val facts = AudioFactsSource { error("provider crashed") }

        observer(audioFacts = facts) { signals() }
            .onBatch(listOf(audio, video))

        assertEquals(listOf(key), analysis.failureBatches.single().map { it.key })
        assertEquals(setOf(MediaCategory.Music), analysis.categoriesByKey[key])
        assertEquals(listOf(MediaKey(MediaType.Video, 2)), analysis.upserted.map { it.key })
    }

    @Test
    fun aRevokedAudioLookupStopsThePage() {
        val audio = recentAudio(1, "Music/", "song.mp3", "audio/mpeg")
        val facts = AudioFactsSource { throw SecurityException("audio access revoked") }
        val observer = observer(audioFacts = facts) { signals() }

        assertThrows(SecurityException::class.java) {
            runBlocking { observer.onBatch(listOf(recentItem(2), audio)) }
        }

        assertTrue(analysis.upserted.isEmpty())
        assertTrue(analysis.failureBatches.isEmpty())
    }

    @Test
    fun keptItemsRetainTheirCategories() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)
        val previous = setOf(MediaCategory.Sensitive)
        analysis.plant(item, FlagPolicy.NONE, kept = true)
        analysis.categoriesByKey[key] = previous

        observer { error("kept items are skipped") }.onBatch(listOf(item))

        assertTrue(analysis.upserted.isEmpty())
        assertTrue(analysis.failureBatches.isEmpty())
        assertTrue(analysis.categoryReplacements.isEmpty())
        assertEquals(previous, analysis.categoriesByKey[key])
    }

    @Test
    fun cancellationDuringUpsertStillWritesCategories() = runTest {
        val item = recentItem(1)
        val upserted = CompletableDeferred<Unit>()
        val finishUpsert = CompletableDeferred<Unit>()
        val records = object : AnalysisRecords by analysis {
            override suspend fun restoreTrashed(keys: Collection<MediaKey>) = analysis.restoreTrashed(keys)

            override suspend fun upsert(results: List<ScanResult>) {
                analysis.upsert(results)
                upserted.complete(Unit)
                finishUpsert.await()
            }

            override suspend fun replaceCategories(key: MediaKey, categories: Set<MediaCategory>) {
                coroutineContext.ensureActive()
                analysis.replaceCategories(key, categories)
            }
        }
        val observer = observer(records) { signals(faces = 2f) }

        val job = launch { observer.onBatch(listOf(item)) }
        upserted.await()
        job.cancel()
        finishUpsert.complete(Unit)
        job.join()

        assertEquals(
            MediaKey(item.type, item.id) to setOf(MediaCategory.People),
            analysis.categoryReplacements.single(),
        )
    }

    @Test
    fun aNewNudePhotoIsListedAndRetriedWhenAnotherDetectorFails() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)
        observer { signals(nsfw = 0.95f).copy(labels = null) }.onBatch(listOf(item))
        assertEquals(ScanCategory.Sensitive, analysis.upserted.single().category)
        val versions = analysis.upserted.map { it.modelVersion }.toSet() - FlagPolicy.INCOMPLETE + FlagPolicy.NONE
        val listed = MediaCategory.Sensitive in analysis.categoriesByKey[key].orEmpty()
        val retried = key in analysis.keysNeedingRescan(versions)
        assertTrue("listed=$listed retried=$retried", listed && retried)
    }

    @Test
    fun aPhotoWhoseNudityCheckFailedIsRetried() = runTest {
        val item = recentItem(1)
        observer { signals().copy(nsfw = null) }.onBatch(listOf(item))
        val row = analysis.upserted.singleOrNull()
        val retried = MediaKey(item.type, item.id) in analysis.keysNeedingRescan(setOf(FlagPolicy.NONE))
        assertTrue("stored as ${row?.category}/${row?.modelVersion}, retried=$retried", retried)
    }

    private suspend fun assertUnflagged(item: MediaItem, signals: ImageSignals) {
        observer { signals }.onBatch(listOf(item))

        val row = analysis.upserted.single()
        assertEquals(MediaKey(item.type, item.id), row.key)
        assertEquals(ScanCategory.Unflagged, row.category)
        assertEquals(FlagPolicy.NONE, row.modelVersion)
        assertEquals(row.key to emptySet<MediaCategory>(), analysis.categoryReplacements.single())
    }

    private fun observer(
        records: AnalysisRecords = analysis,
        audioFacts: AudioFactsSource = AudioFactsSource.NONE,
        nudity: NudityThresholds = FlagPolicy.BALANCED,
        scanVideos: Boolean = true,
        classify: suspend (MediaItem) -> ImageSignals,
    ) = DetectionBatchObserver(
        scanVideos = scanVideos,
        results = records,
        parallelism = 1,
        categoryRule = standardCategoryRules(clock),
        audioFacts = audioFacts,
        nudity = nudity,
        classifyImage = classify,
    )

    private fun recentItem(id: Long, type: MediaType = MediaType.Image): MediaItem =
        testItem(id, type).copy(dateAdded = clock.instant().epochSecond)

    private fun recentAudio(id: Long, folder: String, name: String, mime: String): MediaItem =
        recentItem(id, MediaType.Audio).copy(path = folder + name, mimeType = mime)

    private fun signals(
        nsfw: Float = 0.20f,
        faces: Float = 0f,
        meme: Float = 0f,
        anime: Float = 0.01f,
    ): ImageSignals =
        peopleSignals(faces).copy(
            anime = animeResult(anime),
            nsfw = DetectionResult(
                scores = mapOf(MarqoNsfwDetector.LABEL_NSFW to nsfw),
                detectorId = "marqo-nsfw-384",
                modelVersion = "marqo-v1",
            ),
            labels = DetectionResult(
                scores = mapOf(LabelCategories.MEME to meme),
                detectorId = "mlkit-image-labels-v1",
                modelVersion = "labels-v1",
            ),
        )
}
