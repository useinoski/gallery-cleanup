package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.label.LabelCategories
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.media.category.standardCategoryRules
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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

        observer { signals(nsfw = 0.85f) }.onBatch(items)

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
        val scores = mapOf(1L to 0.90f, 2L to 0.60f, 3L to 0.20f)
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
    fun aMissingDetectorPreservesCategoriesAndStillWritesTheReviewRow() = runTest {
        val item = recentItem(1)
        val key = MediaKey(item.type, item.id)
        val previous = setOf(MediaCategory.Sensitive)
        analysis.categoriesByKey[key] = previous

        observer { signals(faces = 2f).copy(nsfw = null) }.onBatch(listOf(item))

        val row = analysis.upserted.single()
        assertEquals(key, row.key)
        assertEquals(ScanCategory.People, row.category)
        assertEquals(previous, analysis.categoriesByKey[key])
        assertTrue(analysis.categoryReplacements.isEmpty())
    }

    @Test
    fun recentVideoHasVideosAndRecentAudioHasNoCategories() = runTest {
        val video = recentItem(1, MediaType.Video)
        val audio = recentItem(1, MediaType.Audio)
        val expected = mapOf(
            MediaKey(video.type, video.id) to setOf(MediaCategory.Videos),
            MediaKey(audio.type, audio.id) to emptySet(),
        )

        observer { error("only images need the classifier") }.onBatch(listOf(video, audio))

        assertEquals(expected, analysis.categoriesByKey)
        assertEquals(expected, analysis.categoryReplacements.toMap())
        assertEquals(2, analysis.categoryReplacements.size)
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
        classify: suspend (MediaItem) -> ImageSignals,
    ) = DetectionBatchObserver(
        results = records,
        parallelism = 1,
        categoryRule = standardCategoryRules(clock),
        classifyImage = classify,
    )

    private fun recentItem(id: Long, type: MediaType = MediaType.Image): MediaItem =
        testItem(id, type).copy(dateAdded = clock.instant().epochSecond)

    private fun signals(nsfw: Float = 0.20f, faces: Float = 0f, meme: Float = 0f): ImageSignals =
        peopleSignals(faces).copy(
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
