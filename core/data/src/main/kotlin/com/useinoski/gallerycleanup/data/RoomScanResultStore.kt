package com.useinoski.gallerycleanup.data

import androidx.room.withTransaction
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.model.ScanCheckpoint
import com.useinoski.gallerycleanup.model.ScanProgress
import com.useinoski.gallerycleanup.model.ScanRun
import com.useinoski.gallerycleanup.model.ScanStore
import com.useinoski.gallerycleanup.model.TypeProgress
import java.time.Clock
import java.time.LocalDate
import kotlin.jvm.JvmOverloads
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Room implementation of [ScanStore], plus the review rows for keep / trash.
 *
 * The scan contract uses `media_item`, `scan_checkpoint`, `scan_run`, and
 * `scan_type_progress`. [upsertBatch] inserts or replaces a library row and
 * clears `removed`. [markRemoved] records that MediaStore no longer returns
 * the row. It does not delete the file. [observeProgress] reads the run and
 * its per-type rows, and it does not emit for item, checkpoint, or review
 * writes.
 *
 * The review API is not part of [ScanStore]. It uses `scan_results`:
 * [upsert], [recordFailure], [markKept], [markTrashed], [markPending],
 * [remove], [resetReviewed], [keptKeys], and [keysNeedingRescan], along with
 * the pending review flows [observePending], [observePendingCounts], and
 * [observePendingMediaCategoryCounts].
 *
 * [replaceCategories] writes
 * the [MediaCategory] set for one item in `item_category`. An empty set
 * deletes those rows and leaves the review row as it is. [upsert] stores
 * [ReviewStatus.Pending] and [AnalysisOutcome.Scored] for a new or pending
 * row, and it keeps an existing kept or trashed decision. [recordFailure]
 * stores [AnalysisOutcome.Failed] for one key and leaves a kept row alone.
 * [remove] deletes a review row after the
 * system trash dialog succeeds. It is not [markRemoved]. The same call
 * deletes that key's `item_category` rows.
 *
 * Writes are chunked. SQLite rejects a statement with too many `?`
 * placeholders (999 on older builds). A trash batch can be up to 2000 URIs.
 *
 * Obtain an instance with [roomScanResultStore]. There is no DI framework.
 */
class RoomScanResultStore internal constructor(
    private val database: GalleryDatabase,
) : ScanStore {

    private val results = database.scanResultDao()
    private val scans = database.scanStoreDao()
    private val itemCategories = database.itemCategoryDao()

    /**
     * Inserts or replaces each result, matched on [MediaKey].
     *
     * The last copy of a key in [results] wins. Call [keptKeys] before a
     * detector run so files the user kept are not opened again. This method
     * is the backstop when a batch still contains one.
     *
     * A row that is already [ReviewStatus.Kept] or [ReviewStatus.Trashed]
     * keeps that decision. Category, score, model version, time, URI, and
     * outcome are still written from the new result, and the failure count
     * goes back to 0. The status on the argument is ignored: a new row, or a
     * row that was [ReviewStatus.Pending], is stored as [ReviewStatus.Pending]
     * and [AnalysisOutcome.Scored]. A scored write is how a previous failure
     * leaves the rescan set.
     */
    suspend fun upsert(results: List<ScanResult>) {
        if (results.isEmpty()) return
        val latestByKey = LinkedHashMap<MediaKey, ScanResult>(results.size)
        for (result in results) {
            latestByKey[result.key] = result
        }
        writeReviewRows(latestByKey.values.map { result -> result.toEntity() }, WriteMode.Score)
    }

    /**
     * Records that analysis of [key] failed.
     *
     * The row is [AnalysisOutcome.Failed], [ReviewStatus.Pending], category
     * [ScanCategory.Unflagged], confidence 0, and model version
     * [MODEL_VERSION_NONE]. Those category and version values are
     * placeholders. [observePending] and [observePendingCounts] skip the row,
     * so it is not a clean photo. [keysNeedingRescan] returns it until a
     * later [upsert] stores a scored row.
     *
     * A row already marked [ReviewStatus.Kept] is left unchanged.
     * [ReviewStatus.Trashed] stays trashed: the failure fields are written
     * and the failure count goes up by one, and the row does not become
     * pending. [contentUri] is `MediaItem.uri`. It has to be unique in the
     * table.
     *
     * [scannedAtEpochMillis] defaults to the current wall clock. A Kotlin
     * caller can omit it. A Java caller has the two-argument overload from
     * [JvmOverloads] and the three-argument form when the clock is injected.
     */
    @JvmOverloads
    suspend fun recordFailure(
        key: MediaKey,
        contentUri: String,
        scannedAtEpochMillis: Long = System.currentTimeMillis(),
    ) {
        recordFailures(
            listOf(
                AnalysisFailure(
                    key = key,
                    contentUri = contentUri,
                    scannedAtEpochMillis = scannedAtEpochMillis,
                ),
            ),
        )
    }

    /**
     * Records each failed analysis. The last copy of a key in [failures]
     * wins. An empty list does nothing. Kept rows are not written. Each
     * written row's failure count goes up by one.
     */
    suspend fun recordFailures(failures: List<AnalysisFailure>) {
        if (failures.isEmpty()) return
        val latestByKey = LinkedHashMap<MediaKey, AnalysisFailure>(failures.size)
        for (failure in failures) {
            latestByKey[failure.key] = failure
        }
        writeReviewRows(latestByKey.values.map { failure -> failure.toEntity() }, WriteMode.Failure)
    }

    /**
     * Keys the scanner should classify again.
     *
     * A row is included when analysis [AnalysisOutcome.Failed], or when its
     * stored `model_version` is not in [currentModelVersions]. Pass every
     * version string the current pipeline still writes. That includes each
     * detector identity (`detectorId|modelVersion`, the same text [upsert]
     * stores) and each rule name. Detector id is not its own column. A row
     * from another detector has a different string, so passing only one
     * detector's version also returns the other detectors' rows.
     *
     * [ReviewStatus.Kept] and [ReviewStatus.Trashed] rows are excluded. A
     * model update must not open a file the user already decided on, because
     * a later [upsert] would refresh the score and must not clear that
     * decision. Rows whose `media_item` is marked removed are excluded. A
     * review row with no `media_item` row is included. The caller should
     * open only keys it still has bytes for.
     *
     * [currentModelVersions] must be non-empty, and each entry must be
     * non-blank. Include [MODEL_VERSION_NONE] when a clean photo scored by
     * the current pipeline should stay put. Leave it out when a model change
     * should score those clean rows again.
     */
    suspend fun keysNeedingRescan(currentModelVersions: Collection<String>): List<MediaKey> {
        require(currentModelVersions.isNotEmpty()) {
            "Pass at least one current model version."
        }
        require(currentModelVersions.all { version -> version.isNotBlank() }) {
            "Model version is required."
        }
        val versions = currentModelVersions.distinct()
        return results.keysNeedingRescan(
            currentModelVersions = versions,
            kept = ReviewStatus.Kept,
            trashed = ReviewStatus.Trashed,
            failedOutcome = AnalysisOutcome.Failed,
        ).map { row -> MediaKey(type = row.mediaType, id = row.mediaStoreId) }
    }

    /**
     * Stored library rows for [keys] that are still present.
     *
     * Missing keys and rows [markRemoved] has flagged are omitted. The file
     * bytes are not opened. Order matches the first time each key appears
     * in [keys]. The scanner uses this to turn [keysNeedingRescan] into
     * items it can classify. A key with no row here is skipped.
     */
    suspend fun presentItems(keys: Collection<MediaKey>): List<MediaItem> {
        if (keys.isEmpty()) return emptyList()
        val found = HashMap<MediaKey, MediaItem>(keys.size)
        keys.groupBy { key -> key.type }.forEach { (type, grouped) ->
            grouped.map { key -> key.id }.distinct().chunked(ID_CHUNK).forEach { ids ->
                for (row in scans.presentMedia(type, ids)) {
                    val item = row.toItem()
                    found[MediaKey(item.type, item.id)] = item
                }
            }
        }
        val ordered = ArrayList<MediaItem>(found.size)
        val seen = HashSet<MediaKey>(found.size)
        for (key in keys) {
            if (!seen.add(key)) continue
            found[key]?.let { item -> ordered += item }
        }
        return ordered
    }

    /** One current version. Same rules as [keysNeedingRescan]. */
    suspend fun keysNeedingRescan(currentModelVersion: String): List<MediaKey> {
        require(currentModelVersion.isNotBlank()) { "Model version is required." }
        return keysNeedingRescan(listOf(currentModelVersion))
    }

    /**
     * Items in [category] that are still [ReviewStatus.Pending], newest scan
     * first. Kept, trashed, failed, and removed rows are absent.
     * [ScanCategory.Unflagged] is a valid argument; those rows were scored
     * and nothing was suggested.
     *
     * The flow emits the current list, then emits again when `scan_results`
     * or `media_item` changes. Nothing is queried until a collector starts.
     */
    fun observePending(category: ScanCategory): Flow<List<ScanResult>> {
        return results.observeByCategoryAndStatus(
            category = category,
            status = ReviewStatus.Pending,
            failedOutcome = AnalysisOutcome.Failed,
        ).map { rows -> rows.map(ScanResultEntity::toResult) }
    }

    /**
     * Items that have [category] and are still [ReviewStatus.Pending], newest
     * scan first. Membership is a row in `item_category`, so one file can
     * appear under more than one category.
     *
     * An item with no category rows is absent from every list this method
     * serves. That empty set is not a clean score. [ScanCategory.Unflagged],
     * audio that has not been split, and a failed analysis can all have no
     * category rows. Outcome and `failure_count` stay on `scan_results`.
     * Access revoked stays on the scan run. Kept, trashed, failed, and
     * removed rows are absent.
     *
     * The flow emits the current list, then emits again when `item_category`,
     * `scan_results`, or `media_item` changes. Nothing is queried until a
     * collector starts.
     */
    fun observePending(category: MediaCategory): Flow<List<ScanResult>> {
        return itemCategories.observePending(
            category = category,
            status = ReviewStatus.Pending,
            failedOutcome = AnalysisOutcome.Failed,
        ).map { rows -> rows.map(ScanResultEntity::toResult) }
    }

    /**
     * Returns a pending count for each [MediaCategory], using zero
     * when no rows qualify. It uses the same filter as [observePending] so
     * each Home tile shows the count for its list. It excludes kept, trashed,
     * failed, and removed rows and skips unrecognized stored category IDs.
     * The flow emits again when Room detects a change to `item_category`,
     * `scan_results`, or `media_item`.
     */
    fun observePendingMediaCategoryCounts(): Flow<Map<MediaCategory, Int>> {
        return itemCategories.observePendingCounts(
            status = ReviewStatus.Pending,
            failedOutcome = AnalysisOutcome.Failed,
        ).map { rows ->
            val found = rows.mapNotNull { row ->
                MediaCategory.fromId(row.categoryId)?.let { category -> category to row.count }
            }.toMap()
            MediaCategory.entries.associateWith { category -> found[category] ?: 0 }
        }
    }

    /**
     * The Old items list: pending files added more than [months] calendar
     * months ago, oldest first. Worked out from `media_item.date_added` each
     * time, not from `item_category`, so it follows the clock and the
     * window chosen in settings without a rescan. See [OldItemsWindow].
     * Each row carries [ScanResult.sizeBytes].
     */
    fun observePendingOldItems(
        months: Int,
        clock: Clock = Clock.systemDefaultZone(),
    ): Flow<List<ScanResult>> {
        val window = OldItemsWindow.of(months, clock)
        return results.observeAddedBefore(
            cutoff = window.cutoffEpochSeconds,
            floor = window.floorEpochSeconds,
            status = ReviewStatus.Pending,
            failedOutcome = AnalysisOutcome.Failed,
        ).map { rows -> rows.map(SizedScanResultRow::toResult) }
    }

    /** How many items [observePendingOldItems] lists. */
    fun observePendingOldItemsCount(
        months: Int,
        clock: Clock = Clock.systemDefaultZone(),
    ): Flow<Int> {
        val window = OldItemsWindow.of(months, clock)
        return results.observeAddedBeforeCount(
            cutoff = window.cutoffEpochSeconds,
            floor = window.floorEpochSeconds,
            status = ReviewStatus.Pending,
            failedOutcome = AnalysisOutcome.Failed,
        ).distinctUntilChanged()
    }

    /**
     * The Big files list: pending files of at least [minBytes], biggest
     * first. Worked out from `media_item.size`. Each row carries
     * [ScanResult.sizeBytes].
     */
    fun observePendingBigFiles(minBytes: Long = BIG_FILE_MIN_BYTES): Flow<List<ScanResult>> {
        return results.observeAtLeast(
            minBytes = minBytes,
            status = ReviewStatus.Pending,
            failedOutcome = AnalysisOutcome.Failed,
        ).map { rows -> rows.map(SizedScanResultRow::toResult) }
    }

    /** How many items [observePendingBigFiles] lists. */
    fun observePendingBigFilesCount(minBytes: Long = BIG_FILE_MIN_BYTES): Flow<Int> {
        return results.observeAtLeastCount(
            minBytes = minBytes,
            status = ReviewStatus.Pending,
            failedOutcome = AnalysisOutcome.Failed,
        ).distinctUntilChanged()
    }

    /**
     * Total stored size of [keys] in bytes, for the "N moved to trash"
     * message. A key with no `media_item` row adds 0.
     */
    suspend fun totalSize(keys: Collection<MediaKey>): Long {
        var total = 0L
        keys.groupBy { key -> key.type }.forEach { (type, grouped) ->
            grouped.map { key -> key.id }.distinct().chunked(ID_CHUNK).forEach { ids ->
                total += results.totalSize(type, ids)
            }
        }
        return total
    }

    /**
     * Replaces the [MediaCategory] set stored for [key].
     *
     * The previous rows for that key are deleted, then one row is inserted
     * per category. An empty [categories] leaves no rows for the key.
     * `scan_results` is left as it is: [AnalysisOutcome], `failure_count`,
     * [ReviewStatus], and [ScanCategory] stay on that table. A failed item
     * can carry categories and it is still failed.
     */
    suspend fun replaceCategories(key: MediaKey, categories: Set<MediaCategory>) {
        itemCategories.replace(
            mediaStoreId = key.id,
            mediaType = key.type,
            categories = categories,
        )
    }

    /**
     * Pending counts for every category, including zeros. Kept, trashed,
     * failed, and removed rows are not counted. A removed row is counted
     * again after [upsertBatch] marks that media item present. Emits again
     * when `scan_results` or `media_item` changes.
     */
    fun observePendingCounts(): Flow<CategoryCounts> {
        return results.observeCounts(
            status = ReviewStatus.Pending,
            failedOutcome = AnalysisOutcome.Failed,
        ).map { rows ->
            val found = rows.associate { row -> row.category to row.count }
            CategoryCounts(
                pending = ScanCategory.entries.associateWith { category -> found[category] ?: 0 },
            )
        }
    }

    /** Marks these items kept. Keys that are not in the table are ignored. */
    suspend fun markKept(keys: Collection<MediaKey>) {
        updateStatus(keys, ReviewStatus.Kept)
    }

    /**
     * Marks these items trashed. The rows stay until [remove], so the review
     * screen can call [markPending] if the system dialog is cancelled.
     */
    suspend fun markTrashed(keys: Collection<MediaKey>) {
        updateStatus(keys, ReviewStatus.Trashed)
    }

    /**
     * Call for keys returned by a normal MediaStore scan. A trashed row goes
     * back to pending when its file reappears. Kept and pending rows are untouched.
     */
    suspend fun restoreTrashed(keys: Collection<MediaKey>) {
        if (keys.isEmpty()) return
        database.withTransaction {
            keys.groupBy { key -> key.type }.forEach { (type, grouped) ->
                grouped.map { key -> key.id }.distinct().chunked(ID_CHUNK).forEach { ids ->
                    results.restoreTrashed(type, ids, trashed = ReviewStatus.Trashed, pending = ReviewStatus.Pending)
                }
            }
        }
    }

    /**
     * The keys among [keys] whose review row is Trashed. Unknown keys are left
     * out. The scanner asks this first, so it only checks the system trash
     * flag for rows that [restoreTrashed] could change.
     */
    suspend fun trashedKeys(keys: Collection<MediaKey>): Set<MediaKey> {
        if (keys.isEmpty()) return emptySet()
        val found = HashSet<MediaKey>()
        keys.groupBy { key -> key.type }.forEach { (type, grouped) ->
            grouped.map { key -> key.id }.distinct().chunked(ID_CHUNK).forEach { ids ->
                for (row in results.decisionsFor(type, ids)) {
                    if (row.reviewStatus == ReviewStatus.Trashed) {
                        found += MediaKey(type = row.mediaType, id = row.mediaStoreId)
                    }
                }
            }
        }
        return found
    }

    /** Puts these items back to pending. Missing keys are ignored. */
    suspend fun markPending(keys: Collection<MediaKey>) {
        updateStatus(keys, ReviewStatus.Pending)
    }

    /**
     * Deletes these review rows after the system trash request succeeds.
     * This drops the score only. The photo bytes were never stored here.
     * Category rows for the same keys are deleted in the same transaction.
     * Works for any status, so only pass the keys the dialog just trashed.
     */
    suspend fun remove(keys: Collection<MediaKey>) {
        if (keys.isEmpty()) return
        database.withTransaction {
            keys.groupBy { key -> key.type }.forEach { (type, grouped) ->
                grouped.map { key -> key.id }.distinct().chunked(ID_CHUNK).forEach { ids ->
                    itemCategories.deleteByTypeAndIds(type, ids)
                    results.deleteByTypeAndIds(type, ids)
                }
            }
        }
    }

    /**
     * Every kept item becomes pending again. Trashed rows are not changed.
     * The next scan may replace a row that this call returned to pending.
     */
    suspend fun resetReviewed() {
        results.resetStatus(kept = ReviewStatus.Kept, pending = ReviewStatus.Pending)
    }

    /**
     * Identities a later detector pass must not classify again.
     * Only [ReviewStatus.Kept]. Pending rows can be scored again so a newer
     * model can move them. Trashed rows are omitted: MediaStore does not
     * return trashed files unless a query asks for them, and this app does not.
     */
    suspend fun keptKeys(): Set<MediaKey> = keptKeySet()

    override suspend fun upsertBatch(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val latestByKey = LinkedHashMap<MediaKey, MediaItem>(items.size)
        for (item in items) {
            latestByKey[MediaKey(item.type, item.id)] = item
        }
        val rows = latestByKey.values.map { item -> item.toEntity() }
        database.withTransaction {
            rows.chunked(UPSERT_CHUNK).forEach { chunk -> scans.upsertMedia(chunk) }
        }
    }

    override suspend fun markRemoved(keys: List<MediaKey>) {
        if (keys.isEmpty()) return
        database.withTransaction {
            keys.groupBy { key -> key.type }.forEach { (type, grouped) ->
                grouped.map { key -> key.id }.distinct().chunked(ID_CHUNK).forEach { ids ->
                    scans.markRemoved(type, ids)
                }
            }
        }
    }

    override suspend fun presentKeys(type: MediaType): List<MediaKey> = scans.presentKeys(type)

    override suspend fun readCheckpoint(): ScanCheckpoint? = scans.readCheckpoint()?.toModel()

    override suspend fun saveCheckpoint(checkpoint: ScanCheckpoint) {
        scans.saveCheckpoint(checkpoint.toEntity())
    }

    override suspend fun clearCheckpoint() {
        scans.clearCheckpoint()
    }

    override suspend fun readRun(): ScanRun = scans.readRunRows().toRun()

    override suspend fun saveRun(run: ScanRun) {
        val snapshot = run.copy(byType = run.byType.toList())
        database.withTransaction {
            scans.saveRun(
                ScanRunEntity(
                    singleton = SINGLETON,
                    phase = snapshot.phase,
                    mediaStoreVersion = snapshot.mediaStoreVersion,
                    completedVolumeGeneration = snapshot.completedVolumeGeneration,
                    detail = snapshot.detail,
                ),
            )
            scans.deleteProgress()
            if (snapshot.byType.isNotEmpty()) {
                scans.insertProgress(
                    snapshot.byType.mapIndexed { index, progress ->
                        TypeProgressEntity(
                            type = progress.type,
                            scanned = progress.scanned,
                            total = progress.total,
                            position = index,
                        )
                    },
                )
            }
        }
    }

    override fun observeProgress(): Flow<ScanProgress> {
        return scans.observeRunRows()
            .map { rows -> ScanProgress.from(rows.toRun()) }
            .distinctUntilChanged()
    }

    private suspend fun writeReviewRows(rows: List<ScanResultEntity>, mode: WriteMode) {
        if (rows.isEmpty()) return
        database.withTransaction {
            val existing = existingDecisions(rows)
            val writable = ArrayList<ScanResultEntity>(rows.size)
            for (row in rows) {
                val key = MediaKey(type = row.mediaType, id = row.mediaStoreId)
                val prior = existing[key]
                if (mode == WriteMode.Failure && prior?.reviewStatus == ReviewStatus.Kept) {
                    continue
                }
                val status = when (val decision = prior?.reviewStatus) {
                    ReviewStatus.Kept, ReviewStatus.Trashed -> decision
                    else -> ReviewStatus.Pending
                }
                val failures = when (mode) {
                    WriteMode.Score -> 0
                    WriteMode.Failure -> (prior?.failureCount ?: 0) + 1
                }
                writable += row.copy(reviewStatus = status, failureCount = failures)
            }
            writable.chunked(UPSERT_CHUNK).forEach { chunk -> results.upsertAll(chunk) }
        }
    }

    private suspend fun existingDecisions(rows: List<ScanResultEntity>): Map<MediaKey, StoredDecisionRow> {
        val found = HashMap<MediaKey, StoredDecisionRow>()
        rows.groupBy { row -> row.mediaType }.forEach { (type, grouped) ->
            grouped.map { row -> row.mediaStoreId }.distinct().chunked(ID_CHUNK).forEach { ids ->
                for (row in results.decisionsFor(type, ids)) {
                    found[MediaKey(type = row.mediaType, id = row.mediaStoreId)] = row
                }
            }
        }
        return found
    }

    private suspend fun keptKeySet(): Set<MediaKey> {
        return results.keysWithStatus(ReviewStatus.Kept)
            .map { row -> MediaKey(type = row.mediaType, id = row.mediaStoreId) }
            .toSet()
    }

    private suspend fun updateStatus(keys: Collection<MediaKey>, status: ReviewStatus) {
        if (keys.isEmpty()) return
        database.withTransaction {
            keys.groupBy { key -> key.type }.forEach { (type, grouped) ->
                grouped.map { key -> key.id }.distinct().chunked(ID_CHUNK).forEach { ids ->
                    results.updateStatus(type, ids, status)
                }
            }
        }
    }

    private companion object {
        // 10 columns per review row. 90 stays under the old 999-placeholder limit.
        const val UPSERT_CHUNK = 90

        // ids plus the type and status placeholders.
        const val ID_CHUNK = 500
    }
}

private enum class WriteMode {
    Score,
    Failure,
}

internal fun List<RunProgressRow>.toRun(): ScanRun {
    val first = firstOrNull() ?: return ScanRun.IDLE
    val progress = filter { row -> row.progressType != null }
        .sortedBy { row -> row.progressPosition ?: 0 }
        .map { row ->
            TypeProgress(
                type = checkNotNull(row.progressType),
                scanned = checkNotNull(row.progressScanned),
                total = checkNotNull(row.progressTotal),
            )
        }
    return ScanRun(
        phase = first.phase,
        byType = progress,
        mediaStoreVersion = first.mediaStoreVersion,
        completedVolumeGeneration = first.completedVolumeGeneration,
        detail = first.detail,
    )
}

/**
 * Smallest file the Big files list shows: 50 MB (decimal, as Android's
 * storage screens count). A minute of 1080p phone video is well above it;
 * a photo is not.
 */
const val BIG_FILE_MIN_BYTES: Long = 50L * 1000 * 1000

/**
 * The `date_added` range (seconds) that counts as old.
 *
 * Same calendar rule as `OldItemRule` in `:core:media`: a file is old when
 * its local date in [Clock.getZone] is before today minus the window, so
 * the cutoff day itself is not old. A date before 1 Jan 2000 is a reset
 * clock, not an old file, and a future date is never old (it is after the
 * cutoff anyway).
 */
internal data class OldItemsWindow(
    val cutoffEpochSeconds: Long,
    val floorEpochSeconds: Long,
) {
    companion object {
        fun of(months: Int, clock: Clock): OldItemsWindow {
            require(months > 0) { "months must be positive" }
            val zone = clock.zone
            val cutoffDay = LocalDate.now(clock).minusMonths(months.toLong())
            return OldItemsWindow(
                cutoffEpochSeconds = cutoffDay.atStartOfDay(zone).toEpochSecond(),
                floorEpochSeconds = LocalDate.of(2000, 1, 1).atStartOfDay(zone).toEpochSecond(),
            )
        }
    }
}

internal fun SizedScanResultRow.toResult(): ScanResult = result.toResult().copy(sizeBytes = size)
