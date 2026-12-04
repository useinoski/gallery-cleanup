package com.useinoski.gallerycleanup.scan

import android.util.Log
import com.useinoski.gallerycleanup.data.AnalysisFailure
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.media.ScanBatchObserver
import com.useinoski.gallerycleanup.media.category.toRuleMetadata
import com.useinoski.gallerycleanup.model.CategoryRule
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaItemMetadata
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private object NoCategoryRule : CategoryRule {
    override fun categorize(item: MediaItemMetadata): Set<MediaCategory> = emptySet()
}

/**
 * Classifies one MediaStore page and writes the review rows.
 *
 * The scanner can deliver the same page again. A crash after this returns
 * and before the checkpoint is saved is the case the scan contract describes.
 * [AnalysisRecords.upsert] replaces a pending row with the same [MediaKey],
 * so the second delivery does not insert a second row. A row the user has
 * marked kept is skipped and is not rewritten.
 *
 * Before classification, a trashed row returns to pending if its file
 * appears in the batch. Normal MediaStore queries exclude files still in trash.
 * The page was read a little earlier, though, and the user may have trashed
 * one of its files since. So only the rows that are Trashed here are checked
 * against [systemTrash], and a file the system still has in its trash stays
 * Trashed. If that check fails with anything but a [SecurityException], the
 * rows are restored as before; the scanner's reconcile pass at the end still
 * marks a trashed file removed, because a normal query no longer returns it.
 *
 * Videos and audio are not decoded. Videos go to [ScanCategory.Video] and
 * audio goes to [ScanCategory.Audio], which are the manual-review buckets
 * already on the review row. Photos go through [classifyImage]. A photo that
 * scores as clean is still [ScanCategory.Unflagged] with [FlagPolicy.NONE],
 * written by [AnalysisRecords.upsert].
 *
 * A scored item replaces its category rows, even when no categories match.
 * If an image detector fails, the review row still uses the available scores
 * and the existing category rows are preserved.
 *
 * A failure on one item is [AnalysisRecords.recordFailures], not a clean
 * photo. It does not fail the batch. [CancellationException] is rethrown.
 * Cancelling the worker must stop the page, not record the cancelled item
 * as a failure. [SecurityException] stops the page and the scanner records
 * access revoked. Classification results from this page are discarded,
 * including those of siblings that already finished. Partial photo access is
 * not a [SecurityException]; MediaStore just returns the smaller library.
 *
 * At most [parallelism] images are decoded at once. The detectors hop to
 * their own dispatcher inside `classify`, so a dispatcher view would not
 * hold the bound across that hop. The [Semaphore] does. The permit is held
 * for the whole item, including the suspend inside the model.
 */
internal class DetectionBatchObserver(
    private val results: AnalysisRecords,
    private val parallelism: Int = PARALLELISM,
    private val clock: () -> Long = System::currentTimeMillis,
    private val categoryRule: CategoryRule = NoCategoryRule,
    private val systemTrash: SystemTrash = SystemTrash.NONE,
    private val classifyImage: suspend (MediaItem) -> ImageSignals,
) : ScanBatchObserver {
    init {
        require(parallelism > 0) { "parallelism must be positive" }
    }

    private val slots = Semaphore(parallelism)

    override suspend fun onBatch(items: List<MediaItem>) {
        if (items.isEmpty()) return
        coroutineContext.ensureActive()
        val latest = LinkedHashMap<MediaKey, MediaItem>(items.size)
        for (item in items) {
            latest[MediaKey(item.type, item.id)] = item
        }
        restoreUntrashed(latest.keys)
        val kept = results.keptKeys()
        val pending = ArrayList<MediaItem>(latest.size)
        for ((key, item) in latest) {
            if (key !in kept) pending += item
        }
        if (pending.isEmpty()) return
        val revoked = AtomicReference<SecurityException?>(null)
        val outcomes = ArrayList<ItemOutcome>(pending.size)
        val sink = Mutex()
        supervisorScope {
            pending.map { item ->
                async {
                    // A cancel during this batch must not start another item.
                    coroutineContext.ensureActive()
                    slots.withPermit {
                        coroutineContext.ensureActive()
                        if (revoked.get() != null) return@withPermit
                        try {
                            val scored = toResult(item)
                            sink.withLock {
                                if (revoked.get() == null) outcomes += scored
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: SecurityException) {
                            revoked.compareAndSet(null, failure)
                        } catch (failure: Exception) {
                            Log.w(TAG, "item ${item.type} ${item.id} was not classified", failure)
                            val failed = ItemOutcome.Failed(
                                AnalysisFailure(
                                    key = MediaKey(item.type, item.id),
                                    contentUri = item.uri,
                                    scannedAtEpochMillis = clock(),
                                ),
                            )
                            sink.withLock {
                                if (revoked.get() == null) outcomes += failed
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        revoked.get()?.let { failure -> throw failure }
        val scored = ArrayList<ItemOutcome.Scored>(outcomes.size)
        val failed = ArrayList<AnalysisFailure>(outcomes.size)
        for (outcome in outcomes) {
            when (outcome) {
                is ItemOutcome.Scored -> scored += outcome
                is ItemOutcome.Failed -> failed += outcome.failure
            }
        }
        if (scored.isNotEmpty()) {
            coroutineContext.ensureActive()
            withContext(NonCancellable) {
                results.upsert(scored.map { it.result })
                for (outcome in scored) {
                    val categories = outcome.categories ?: continue
                    results.replaceCategories(outcome.result.key, categories)
                }
            }
        }
        if (failed.isNotEmpty()) results.recordFailures(failed)
    }

    /** Trashed rows in this page go back to pending, unless the system still has them in its trash. */
    private suspend fun restoreUntrashed(keys: Collection<MediaKey>) {
        val trashedRows = results.trashedKeys(keys)
        if (trashedRows.isEmpty()) return
        val stillInTrash = try {
            systemTrash.trashed(trashedRows)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (revoked: SecurityException) {
            throw revoked
        } catch (failure: Exception) {
            Log.w(TAG, "system trash check failed; restoring ${trashedRows.size} rows", failure)
            emptySet()
        }
        results.restoreTrashed(trashedRows - stillInTrash)
    }

    private suspend fun toResult(item: MediaItem): ItemOutcome.Scored {
        val signals = if (item.type == MediaType.Image) classifyImage(item) else null
        val decision = when (item.type) {
            MediaType.Video -> FlagDecision(ScanCategory.Video, RULE_CONFIDENCE, FlagPolicy.VIDEO_RULE)
            MediaType.Audio -> FlagDecision(ScanCategory.Audio, RULE_CONFIDENCE, FlagPolicy.AUDIO_RULE)
            MediaType.Image -> FlagPolicy.decide(checkNotNull(signals))
        }
        val result = row(item, decision)
        val categories = detectorCategories(signals, item.type)
            ?.let { it + categoryRule.categorize(item.toRuleMetadata()) }
        return ItemOutcome.Scored(result, categories)
    }

    /**
     * Music and other audio categories need `IS_MUSIC` in [MediaItem].
     * A null set preserves the category rows when an image detector fails.
     */
    private fun detectorCategories(signals: ImageSignals?, type: MediaType): Set<MediaCategory>? =
        when (type) {
            MediaType.Video -> setOf(MediaCategory.Videos)
            MediaType.Audio -> emptySet()
            MediaType.Image -> {
                val image = checkNotNull(signals)
                if (image.nsfw == null || image.faces == null || image.labels == null) null
                else FlagPolicy.categories(image)
            }
        }

    private fun row(item: MediaItem, decision: FlagDecision): ScanResult {
        return ScanResult(
            mediaStoreId = item.id,
            contentUri = item.uri,
            mediaType = item.type,
            category = decision.category,
            confidence = decision.confidence,
            modelVersion = decision.modelVersion,
            scannedAtEpochMillis = clock(),
        )
    }

    private sealed interface ItemOutcome {
        data class Scored(val result: ScanResult, val categories: Set<MediaCategory>?) : ItemOutcome
        data class Failed(val failure: AnalysisFailure) : ItemOutcome
    }

    private companion object {
        const val TAG = "GalleryScan"
        const val PARALLELISM = 2
        const val RULE_CONFIDENCE = 1f
    }
}
