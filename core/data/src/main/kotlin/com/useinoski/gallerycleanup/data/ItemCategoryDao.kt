package com.useinoski.gallerycleanup.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.TypeConverters
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.flow.Flow

/**
 * SQL for [ItemCategoryEntity].
 *
 * [replace] is the write. It deletes the item's category rows and inserts the
 * new set. An empty set leaves no rows and does not write a clean marker.
 * `scan_results` is not updated here: outcome, failure count, and review
 * status stay on that table.
 *
 * [observePending] reads items that have [category], are still pending, were
 * scored, and are still present. A failed row can have category rows and
 * still stay out of this list. An item with no category rows is in no list.
 *
 * [categoryIds] reads the stored ids and drops any string
 * [MediaCategoryConverter.fromId] does not know. The row stays in the table.
 */
@Dao
@TypeConverters(MediaCategoryConverter::class)
abstract class ItemCategoryDao {
    private val categoryConverter = MediaCategoryConverter()

    @Insert
    abstract suspend fun insertAll(rows: List<ItemCategoryEntity>)

    /** Inserts the rows that are not stored yet and leaves the others alone. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertMissing(rows: List<ItemCategoryEntity>)

    @Query(
        """
        DELETE FROM item_category
        WHERE media_store_id = :mediaStoreId AND media_type = :mediaType
        """,
    )
    abstract suspend fun deleteFor(mediaStoreId: Long, mediaType: MediaType)

    @Query(
        """
        DELETE FROM item_category
        WHERE media_type = :type AND media_store_id IN (:ids)
        """,
    )
    abstract suspend fun deleteByTypeAndIds(type: MediaType, ids: List<Long>)

    @Query("DELETE FROM item_category")
    abstract suspend fun deleteAll()

    @Query(
        """
        SELECT category_id FROM item_category
        WHERE media_store_id = :mediaStoreId AND media_type = :mediaType
        """,
    )
    protected abstract suspend fun storedCategoryIds(mediaStoreId: Long, mediaType: MediaType): List<String>

    /**
     * Categories stored for this item. An id this build does not know is
     * omitted. The underlying row is not deleted.
     */
    open suspend fun categoryIds(mediaStoreId: Long, mediaType: MediaType): List<MediaCategory> {
        return storedCategoryIds(mediaStoreId, mediaType).mapNotNull(categoryConverter::fromId)
    }

    /**
     * Drops the category rows for this item and inserts [categories].
     *
     * Empty [categories] stops after the delete. The review row is unchanged,
     * including a [AnalysisOutcome.Failed] row and its `failure_count`.
     */
    @Transaction
    open suspend fun replace(
        mediaStoreId: Long,
        mediaType: MediaType,
        categories: Set<MediaCategory>,
    ) {
        deleteFor(mediaStoreId, mediaType)
        if (categories.isEmpty()) return
        insertAll(
            categories.map { category ->
                ItemCategoryEntity(
                    mediaStoreId = mediaStoreId,
                    mediaType = mediaType,
                    category = category.id,
                )
            },
        )
    }

    @Query(OBSERVE_PENDING_BY_MEDIA_CATEGORY_SQL)
    abstract fun observePending(
        category: MediaCategory,
        status: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): Flow<List<ScanResultEntity>>

    /**
     * Counts matching rows by stored category ID in a single query
     * across all categories. It applies the same review status, analysis
     * outcome, and present-file filters as [observePending] without changing
     * that query.
     */
    @Query(OBSERVE_PENDING_COUNTS_SQL)
    abstract fun observePendingCounts(
        status: ReviewStatus,
        failedOutcome: AnalysisOutcome,
    ): Flow<List<MediaCategoryCountRow>>

    /** Every row with [status] that is still in the library, and whether it is in one of [sensitive]. */
    @Query(OBSERVE_WITH_SENSITIVITY_SQL)
    abstract fun observeWithSensitivity(
        status: ReviewStatus,
        sensitive: List<MediaCategory>,
    ): Flow<List<SensitivityRow>>

    @Query(OBSERVE_STATUS_COUNT_SQL)
    abstract fun observeStatusCount(status: ReviewStatus): Flow<Int>
}

/** A review row, and whether the file is in a blurred list. */
data class SensitivityRow(
    @Embedded val row: ScanResultEntity,
    val sensitive: Boolean,
)

data class MediaCategoryCountRow(val categoryId: String, val count: Int)

/**
 * Screenshots and chat images are no longer review lists. Their
 * `item_category` rows may still exist (the scanner can write them), but the
 * pending list and the counts skip them. An item that also has another
 * category still shows up under that one. These literals equal
 * `MediaCategory.Screenshots.id` and `MediaCategory.ChatImages.id`; a test
 * checks it, because an annotation needs a compile-time constant and an enum
 * property is not one.
 */
internal const val HIDDEN_SCREENSHOTS_ID: String = "screenshots"
internal const val HIDDEN_CHAT_IMAGES_ID: String = "chat-images"
private const val HIDDEN_CATEGORY_IDS_SQL = "'$HIDDEN_SCREENSHOTS_ID', '$HIDDEN_CHAT_IMAGES_ID'"

/**
 * Pending scored rows that have this category and are still in the library.
 *
 * The join is the same present-file test as [ScanResultDao]: a missing
 * `media_item` row stays visible, and `removed = 1` hides the row. Category
 * membership is `item_category`, not `scan_results.category`. Hidden
 * categories (see [HIDDEN_SCREENSHOTS_ID]) never match.
 */
private const val OBSERVE_PENDING_BY_MEDIA_CATEGORY_SQL = """
    SELECT scan_results.*
    FROM scan_results
    INNER JOIN item_category
        ON item_category.media_store_id = scan_results.media_store_id
        AND item_category.media_type = scan_results.media_type
    LEFT JOIN media_item
        ON media_item.type = scan_results.media_type
        AND media_item.media_id = scan_results.media_store_id
    WHERE item_category.category_id = :category
        AND scan_results.review_status = :status
        AND scan_results.analysis_outcome != :failedOutcome
        AND (media_item.media_id IS NULL OR media_item.removed = 0)
        AND item_category.category_id NOT IN ($HIDDEN_CATEGORY_IDS_SQL)
    ORDER BY scan_results.scanned_at_epoch_millis DESC, scan_results.media_store_id DESC
"""

private const val OBSERVE_PENDING_COUNTS_SQL = """
        SELECT item_category.category_id AS categoryId, COUNT(*) AS count
        FROM scan_results
        INNER JOIN item_category
            ON item_category.media_store_id = scan_results.media_store_id
            AND item_category.media_type = scan_results.media_type
        LEFT JOIN media_item
            ON media_item.type = scan_results.media_type
            AND media_item.media_id = scan_results.media_store_id
        WHERE scan_results.review_status = :status
            AND scan_results.analysis_outcome != :failedOutcome
            AND (media_item.media_id IS NULL OR media_item.removed = 0)
            AND item_category.category_id NOT IN ($HIDDEN_CATEGORY_IDS_SQL)
        GROUP BY item_category.category_id
        """

private const val STATUS_AND_PRESENT_SQL = """
    LEFT JOIN media_item
        ON media_item.type = scan_results.media_type
        AND media_item.media_id = scan_results.media_store_id
    WHERE scan_results.review_status = :status
        AND (media_item.media_id IS NULL OR media_item.removed = 0)
"""

private const val OBSERVE_WITH_SENSITIVITY_SQL = """
    SELECT scan_results.*, EXISTS(
        SELECT 1 FROM item_category
        WHERE item_category.media_store_id = scan_results.media_store_id
            AND item_category.media_type = scan_results.media_type
            AND item_category.category_id IN (:sensitive)
    ) AS sensitive
    FROM scan_results
    $STATUS_AND_PRESENT_SQL
    ORDER BY scan_results.scanned_at_epoch_millis DESC, scan_results.media_store_id DESC
"""

private const val OBSERVE_STATUS_COUNT_SQL = "SELECT COUNT(*) FROM scan_results $STATUS_AND_PRESENT_SQL"
