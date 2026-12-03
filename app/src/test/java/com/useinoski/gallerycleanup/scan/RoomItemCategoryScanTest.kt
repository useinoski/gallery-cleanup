package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.data.roomScanResultStore
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.media.category.standardCategoryRules
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaType
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The scan writes `item_category` through the real Room store, and the review
 * list reads it back with `observePending(MediaCategory)`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomItemCategoryScanTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-26T12:00:00Z"), ZoneOffset.UTC)
    private val store by lazy { roomScanResultStore(RuntimeEnvironment.getApplication()) }
    private val item = MediaItem(
        id = 7_000_001L,
        uri = "content://media/external/image/media/7000001",
        type = MediaType.Image,
        dateAdded = clock.instant().epochSecond,
        size = 2_048,
        path = "DCIM/Camera/IMG_1.jpg",
        mimeType = "image/jpeg",
    )

    @Test
    fun scoredRescanMovesTheItemAndAFailedRescanKeepsIt() = runBlocking {
        scan(nsfw = 0.60f)
        assertEquals(listOf(item.id), ids(MediaCategory.Immodest))
        assertEquals(emptyList<Long>(), ids(MediaCategory.Sensitive))

        scan(nsfw = 0.90f)
        assertEquals(emptyList<Long>(), ids(MediaCategory.Immodest))
        assertEquals(listOf(item.id), ids(MediaCategory.Sensitive))

        // A decode failure: the row is Failed, so review hides it, but no
        // category row is touched. A plain scored upsert (which does not write
        // categories) brings it back into the same list.
        observer { error("decode failed") }.onBatch(listOf(item))
        assertEquals(emptyList<Long>(), ids(MediaCategory.Sensitive))
        store.upsert(
            listOf(
                ScanResult(
                    mediaStoreId = item.id,
                    contentUri = item.uri,
                    mediaType = item.type,
                    category = ScanCategory.Sensitive,
                    confidence = 0.9f,
                    modelVersion = "test",
                    scannedAtEpochMillis = 1L,
                ),
            ),
        )
        assertEquals(setOf(MediaCategory.Sensitive), listsHolding())

        scan(nsfw = 0.10f)
        assertEquals(emptySet<MediaCategory>(), listsHolding())
        assertEquals(emptyList<Long>(), ids(MediaCategory.Sensitive))
    }

    private suspend fun scan(nsfw: Float) = observer { signals(nsfw) }.onBatch(listOf(item))

    /** Every review list the item currently appears in. */
    private suspend fun listsHolding(): Set<MediaCategory> =
        MediaCategory.entries.filter { category -> item.id in ids(category) }.toSet()

    private suspend fun ids(category: MediaCategory): List<Long> =
        store.observePending(category).first().map { it.mediaStoreId }

    private fun observer(classify: suspend (MediaItem) -> ImageSignals) = DetectionBatchObserver(
        results = RoomAnalysisRecords(store),
        parallelism = 1,
        categoryRule = standardCategoryRules(clock),
        classifyImage = classify,
    )

    private fun signals(nsfw: Float): ImageSignals = peopleSignals(0f).copy(
        nsfw = DetectionResult(
            scores = mapOf(MarqoNsfwDetector.LABEL_NSFW to nsfw),
            detectorId = "marqo-nsfw-384",
            modelVersion = "marqo-v1",
        ),
        labels = DetectionResult(emptyMap(), "mlkit-image-labels-v1", "labels-v1"),
    )
}
