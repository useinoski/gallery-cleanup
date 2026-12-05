package com.useinoski.gallerycleanup.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Upsert
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.flow.Flow

/**
 * SQL for [ScanResultEntity]. Other modules call [RoomScanResultStore], not this.
 *
 * Counts and the pending list join `media_item` so a file the scanner has
 * marked removed is left out. A review row with no `media_item` row stays:
 * nothing has marked it removed. The same queries skip
 * [AnalysisOutcome.Failed], so a failed pass is not a clean
 * [ScanCategory.Unflagged] photo.
 *
 * Room registers every table named in the SQL with the invalidation tracker.
 * A write to `media_item.removed` wakes [observeByCategoryAndStatus] and
 * [observeCounts] even though `scan_results` did not change.
 */
@Dao
interface ScanResultDao {
    @Upsert
    suspend fun upsertAll(rows: List<ScanResultEntity>)

    @Query(OBSERVE_BY_CATEGORY_SQL)
    fun observeByCategoryAndStatus(
        category: ScanCategory,
        status: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): Flow<List<ScanResultEntity>>

    @Query(OBSERVE_COUNTS_SQL)
    fun observeCounts(
        status: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): Flow<List<CategoryCountRow>>

    @Query(
        """
        UPDATE scan_results
        SET review_status = :status
        WHERE media_type = :type AND media_store_id IN (:ids)
        """,
    )
    suspend fun updateStatus(type: MediaType, ids: List<Long>, status: ReviewStatus)

    @Query(
        """
        DELETE FROM scan_results
        WHERE media_type = :type AND media_store_id IN (:ids)
        """,
    )
    suspend fun deleteByTypeAndIds(type: MediaType, ids: List<Long>)

    @Query(
        """
        UPDATE scan_results
        SET review_status = :pending
        WHERE review_status = :kept
        """,
    )
    suspend fun resetStatus(kept: ReviewStatus, pending: ReviewStatus)

    @Query(
        """
        UPDATE scan_results
        SET review_status = :pending
        WHERE media_type = :type AND media_store_id IN (:ids) AND review_status = :trashed
        """,
    )
    suspend fun restoreTrashed(type: MediaType, ids: List<Long>, trashed: ReviewStatus, pending: ReviewStatus)

    @Query(
        """
        SELECT media_store_id, media_type
        FROM scan_results
        WHERE review_status = :status
        """,
    )
    suspend fun keysWithStatus(status: ReviewStatus): List<MediaKeyRow>

    @Query(KEYS_NEEDING_RESCAN_SQL)
    suspend fun keysNeedingRescan(
        currentModelVersions: Collection<String>,
        kept: ReviewStatus,
        trashed: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): List<MediaKeyRow>

    @Query(
        """
        SELECT media_store_id, media_type, review_status, failure_count
        FROM scan_results
        WHERE media_type = :type AND media_store_id IN (:ids)
        """,
    )
    suspend fun decisionsFor(type: MediaType, ids: List<Long>): List<StoredDecisionRow>

    @Query(
        """
        SELECT * FROM scan_results
        WHERE media_store_id = :id AND media_type = :type
        LIMIT 1
        """,
    )
    suspend fun find(id: Long, type: MediaType): ScanResultEntity?

    /**
     * Pending scored files whose `date_added` (seconds) is at least [floor]
     * and before [cutoff], oldest first. A file needs a present `media_item`
     * row here: without one there is no date to read.
     */
    @Query(OBSERVE_ADDED_BEFORE_SQL)
    fun observeAddedBefore(
        cutoff: Long,
        floor: Long,
        status: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): Flow<List<SizedScanResultRow>>

    /** How many rows [observeAddedBefore] returns, with the same filters. */
    @Query(COUNT_ADDED_BEFORE_SQL)
    fun observeAddedBeforeCount(
        cutoff: Long,
        floor: Long,
        status: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): Flow<Int>

    /** Pending scored files of at least [minBytes], biggest first. */
    @Query(OBSERVE_AT_LEAST_SQL)
    fun observeAtLeast(
        minBytes: Long,
        status: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): Flow<List<SizedScanResultRow>>

    /** How many rows [observeAtLeast] returns, with the same filters. */
    @Query(COUNT_AT_LEAST_SQL)
    fun observeAtLeastCount(
        minBytes: Long,
        status: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): Flow<Int>

    /** Sum of `media_item.size` for these ids. Ids with no row add nothing. */
    @Query(
        """
        SELECT COALESCE(SUM(size), 0) FROM media_item
        WHERE type = :type AND media_id IN (:ids)
        """,
    )
    suspend fun totalSize(type: MediaType, ids: List<Long>): Long
}

/** A review row plus its file size from `media_item`. */
data class SizedScanResultRow(
    @Embedded
    val result: ScanResultEntity,
    @ColumnInfo(name = "item_size")
    val size: Long,
)

data class CategoryCountRow(
    val category: ScanCategory,
    val count: Int,
)

data class MediaKeyRow(
    @ColumnInfo(name = "media_store_id")
    val mediaStoreId: Long,
    @ColumnInfo(name = "media_type")
    val mediaType: MediaType,
)

data class StoredDecisionRow(
    @ColumnInfo(name = "media_store_id")
    val mediaStoreId: Long,
    @ColumnInfo(name = "media_type")
    val mediaType: MediaType,
    @ColumnInfo(name = "review_status")
    val reviewStatus: ReviewStatus,
    @ColumnInfo(name = "failure_count")
    val failureCount: Int,
)

/**
 * A review row is visible when its media item is missing or still present.
 *
 * `media_item` is joined on the same pair the scanner writes: `type` plus
 * `media_id` here, `media_type` plus `media_store_id` on the review row.
 * `removed = 0` is the present flag. A missing media row makes `media_id`
 * null, and that row stays visible. `NOT EXISTS (... removed = 1)` is the
 * same test; the join is what this query uses so the pending list can keep
 * `scan_results.*`.
 */
private const val PRESENT_MEDIA_JOIN = """
    LEFT JOIN media_item
        ON media_item.type = scan_results.media_type
        AND media_item.media_id = scan_results.media_store_id
"""

private const val STILL_PRESENT = "(media_item.media_id IS NULL OR media_item.removed = 0)"

private const val OBSERVE_BY_CATEGORY_SQL = """
    SELECT scan_results.*
    FROM scan_results
    $PRESENT_MEDIA_JOIN
    WHERE scan_results.category = :category
        AND scan_results.review_status = :status
        AND scan_results.analysis_outcome != :failedOutcome
        AND $STILL_PRESENT
    ORDER BY scan_results.scanned_at_epoch_millis DESC, scan_results.media_store_id DESC
"""

private const val OBSERVE_COUNTS_SQL = """
    SELECT scan_results.category AS category, COUNT(*) AS count
    FROM scan_results
    $PRESENT_MEDIA_JOIN
    WHERE scan_results.review_status = :status
        AND scan_results.analysis_outcome != :failedOutcome
        AND $STILL_PRESENT
    GROUP BY scan_results.category
"""

private const val KEYS_NEEDING_RESCAN_SQL = """
    SELECT scan_results.media_store_id AS media_store_id,
        scan_results.media_type AS media_type
    FROM scan_results
    $PRESENT_MEDIA_JOIN
    WHERE scan_results.review_status != :kept
        AND scan_results.review_status != :trashed
        AND (
            scan_results.analysis_outcome = :failedOutcome
            OR scan_results.model_version NOT IN (:currentModelVersions)
        )
        AND $STILL_PRESENT
"""

/**
 * The derived lists (Old items, Big files) need the `media_item` row, so this
 * is an inner join and a removed file is left out.
 */
private const val SIZED_PENDING_FROM = """
    FROM scan_results
    INNER JOIN media_item
        ON media_item.type = scan_results.media_type
        AND media_item.media_id = scan_results.media_store_id
    WHERE scan_results.review_status = :status
        AND scan_results.analysis_outcome != :failedOutcome
        AND media_item.removed = 0
"""

private const val ADDED_BEFORE_FILTER = """
        AND media_item.date_added >= :floor
        AND media_item.date_added < :cutoff
"""

private const val OBSERVE_ADDED_BEFORE_SQL = """
    SELECT scan_results.*, media_item.size AS item_size
    $SIZED_PENDING_FROM
    $ADDED_BEFORE_FILTER
    ORDER BY media_item.date_added ASC, scan_results.media_store_id ASC
"""

private const val COUNT_ADDED_BEFORE_SQL = """
    SELECT COUNT(*)
    $SIZED_PENDING_FROM
    $ADDED_BEFORE_FILTER
"""

private const val OBSERVE_AT_LEAST_SQL = """
    SELECT scan_results.*, media_item.size AS item_size
    $SIZED_PENDING_FROM
        AND media_item.size >= :minBytes
    ORDER BY media_item.size DESC, scan_results.media_store_id DESC
"""

private const val COUNT_AT_LEAST_SQL = """
    SELECT COUNT(*)
    $SIZED_PENDING_FROM
        AND media_item.size >= :minBytes
"""
