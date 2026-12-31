package com.useinoski.gallerycleanup.scan

import android.util.Log
import com.useinoski.gallerycleanup.data.AnalysisFailure
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.media.AudioFacts
import com.useinoski.gallerycleanup.media.AudioFactsSource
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
 * Audio always goes to [ScanCategory.Audio], the manual-review bucket on
 * the review row. Photos and videos go through [classifyImage]:
 * for a video it scores a few frames and merges them. A video is listed only
 * when a frame matches ([FlagPolicy.decideVideo]), not just because it is a
 * video. A photo or video that scores as clean is [ScanCategory.Unflagged]
 * with [FlagPolicy.NONE], written by [AnalysisRecords.upsert].
 *
 * Audio files go through [classifyAudio], the music model. When it heard
 * the file, it decides Music or OtherAudio ([FlagPolicy.audioCategories]);
 * when it returns null (failed, or not wired) the file is OtherAudio.
 *
 * [categoryRule] also splits audio by metadata, which needs IS_MUSIC and
 * IS_RECORDING; the answer above replaces that split. [MediaItem] does not
 * carry the two flags, so the page makes ONE [AudioFactsSource.facts] call
 * for all its audio ids before any item is classified. The rescan pass rebuilds items from Room, so it gets
 * the flags the same way. If that lookup throws a [SecurityException] the
 * page stops as access revoked. Any other failure records each audio item in
 * the page as failed (so it is tried again later) and the photos and videos
 * in the page still go through.
 *
 * A scored item replaces its category rows, even when no categories match.
 * If a detector fails, the review row still uses the available scores, the
 * lists they match are added to the existing category rows, and the row is
 * stored as [FlagPolicy.INCOMPLETE] so the rescan pass checks it again.
 *
 * A failure on one item is [AnalysisRecords.recordFailures], not a clean
 * photo. It does not fail the batch. [CancellationException] is rethrown.
 * Cancelling the worker must stop the page, not record the cancelled item
 * as a failure. [SecurityException] stops the page and the scanner records
 * access revoked. Classification results from this page are discarded,
 * including those of siblings that already finished. Partial photo access is
 * not a [SecurityException]; MediaStore just returns the smaller library.
 *
 * [scanVideos] is the Home "Scan videos" switch, read once per pass. When it
 * is off a video is not decoded: it gets an Unflagged row with
 * [FlagPolicy.VIDEO_SKIPPED] and its category rows are left alone, so a
 * later pass with videos on scores it.
 *
 * [nudity] is the cutoff pair for the whole pass. The settings screen picks
 * it; [NudityRescore] reads it once when the pass opens.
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
    private val audioFacts: AudioFactsSource = AudioFactsSource.NONE,
    private val nudity: NudityThresholds = FlagPolicy.BALANCED,
    private val scanVideos: Boolean = true,
    private val classifyAudio: suspend (MediaItem) -> DetectionResult? = { null },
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
        val audio = lookUpAudio(pending)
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
                            val scored = toResult(item, audio)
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
                    if (outcome.complete) {
                        results.replaceCategories(outcome.result.key, categories)
                    } else if (categories.isNotEmpty()) {
                        results.addCategories(outcome.result.key, categories)
                    }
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

    /**
     * One lookup for every audio item in the page. A failure other than
     * cancel or [SecurityException] is kept in the [Result] and rethrown per
     * audio item in [toResult], which records that item as failed.
     */
    private suspend fun lookUpAudio(items: List<MediaItem>): Result<Map<Long, AudioFacts>> {
        val ids = items.mapNotNull { item -> if (item.type == MediaType.Audio) item.id else null }
        if (ids.isEmpty()) return Result.success(emptyMap())
        return try {
            Result.success(audioFacts.facts(ids))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (revoked: SecurityException) {
            throw revoked
        } catch (failure: Exception) {
            Log.w(TAG, "audio flag lookup failed for ${ids.size} items", failure)
            Result.failure(failure)
        }
    }

    private suspend fun toResult(item: MediaItem, audio: Result<Map<Long, AudioFacts>>): ItemOutcome.Scored {
        val facts = if (item.type == MediaType.Audio) {
            audio.getOrThrow()[item.id] ?: AudioFacts.NONE
        } else {
            AudioFacts.NONE
        }
        if (item.type == MediaType.Video && !scanVideos) {
            val skipped = FlagDecision(ScanCategory.Unflagged, 0f, FlagPolicy.VIDEO_SKIPPED)
            return ItemOutcome.Scored(row(item, skipped), categories = null)
        }
        val signals = if (item.type == MediaType.Audio) null else classifyImage(item)
        val decision = when (item.type) {
            MediaType.Video -> FlagPolicy.decideVideo(checkNotNull(signals), nudity)
            MediaType.Audio -> FlagDecision(ScanCategory.Audio, RULE_CONFIDENCE, FlagPolicy.AUDIO_RULE)
            MediaType.Image -> FlagPolicy.decide(checkNotNull(signals), nudity)
        }
        val complete = signals == null || allDetectorsAnswered(signals, item.type)
        val result = row(item, if (complete) decision else decision.copy(modelVersion = FlagPolicy.INCOMPLETE))
        val ruleCategories = categoryRule.categorize(item.toRuleMetadata(facts))
        val categories = if (item.type == MediaType.Audio) {
            FlagPolicy.audioCategories(classifyAudio(item), ruleCategories)
        } else {
            detectorCategories(signals, item.type) + ruleCategories
        }
        return ItemOutcome.Scored(result, categories, complete)
    }

    /**
     * Categories from the detectors and the media type. Music and OtherAudio
     * come from [FlagPolicy.audioCategories], not from here.
     */
    private fun detectorCategories(signals: ImageSignals?, type: MediaType): Set<MediaCategory> =
        when (type) {
            MediaType.Video -> FlagPolicy.videoCategories(checkNotNull(signals), nudity)
            MediaType.Audio -> emptySet()
            MediaType.Image -> FlagPolicy.categories(checkNotNull(signals), nudity)
        }

    /**
     * False when a detector that runs on every item of this type failed.
     * Faces are not used for videos. The music check does not count: it
     * fails when the phone has no decoder for the sound track, and such a
     * video would be scored again on every scan.
     */
    private fun allDetectorsAnswered(signals: ImageSignals, type: MediaType): Boolean =
        signals.nsfw != null && signals.labels != null && signals.anime != null &&
            signals.alcoholGambling != null && (type == MediaType.Video || signals.faces != null)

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
        /** Null [categories] leaves the stored lists alone. Not [complete] only adds to them. */
        data class Scored(
            val result: ScanResult,
            val categories: Set<MediaCategory>?,
            val complete: Boolean = true,
        ) : ItemOutcome
        data class Failed(val failure: AnalysisFailure) : ItemOutcome
    }

    private companion object {
        const val TAG = "GalleryScan"
        const val PARALLELISM = 2
        const val RULE_CONFIDENCE = 1f
    }
}
