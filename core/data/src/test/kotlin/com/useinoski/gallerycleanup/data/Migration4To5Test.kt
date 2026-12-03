package com.useinoski.gallerycleanup.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.useinoski.gallerycleanup.model.MediaCategory
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Opens a version 4 database from `4.json`, runs [MIGRATION_4_5], and checks
 * the result against `5.json`. Only `screenshots` and `chat-images` rows in
 * `item_category` may go. `scan_results` must come through unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration4To5Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        GalleryDatabase::class.java,
    )

    @Test
    fun migrate4To5DeletesOnlyScreenshotAndChatImageCategoryRows() {
        // The SQL literals are the stored ids.
        assertEquals("screenshots", MediaCategory.Screenshots.id)
        assertEquals("chat-images", MediaCategory.ChatImages.id)
        val shots = MediaCategory.Screenshots.id
        val chat = MediaCategory.ChatImages.id
        val people = MediaCategory.People.id

        helper.createDatabase(DB_NAME, 4).use { db ->
            ROWS.forEach { db.insertReviewRow(it) }
            listOf(
                1L to shots,
                2L to chat,
                3L to shots, 3L to people,
                4L to chat, 4L to MediaCategory.Videos.id,
                5L to MediaCategory.Sensitive.id,
                6L to "not_a_category",
            ).forEach { (id, category) ->
                db.execSQL(
                    "INSERT INTO item_category (media_store_id, media_type, category_id) VALUES (?, 'Image', ?)",
                    arrayOf<Any>(id, category),
                )
            }
        }

        helper.runMigrationsAndValidate(DB_NAME, 5, true, MIGRATION_4_5).use { db ->
            assertEquals(5, db.version)
            assertEquals(emptySet<String>(), db.categoryIds(1))
            assertEquals(emptySet<String>(), db.categoryIds(2))
            assertEquals(setOf(people), db.categoryIds(3))
            assertEquals(setOf(MediaCategory.Videos.id), db.categoryIds(4))
            assertEquals(setOf(MediaCategory.Sensitive.id), db.categoryIds(5))
            assertEquals(setOf("not_a_category"), db.categoryIds(6))
            assertEquals(4, db.count("SELECT COUNT(*) FROM item_category"))

            assertEquals(ROWS.size, db.count("SELECT COUNT(*) FROM scan_results"))
            ROWS.forEach { row ->
                assertEquals(row, db.reviewRow(row.id))
            }
        }
    }

    private data class Row(
        val id: Long,
        val category: String,
        val reviewStatus: String,
        val outcome: String,
        val failureCount: Int,
        val confidence: Double,
        val modelVersion: String,
        val scannedAt: Long,
    )

    private fun SupportSQLiteDatabase.insertReviewRow(row: Row) {
        execSQL(
            "INSERT INTO scan_results (media_store_id, media_type, content_uri, category, confidence, " +
                "model_version, scanned_at_epoch_millis, review_status, analysis_outcome, failure_count) " +
                "VALUES (?, 'Image', ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any>(
                row.id, "content://media/${row.id}", row.category, row.confidence, row.modelVersion,
                row.scannedAt, row.reviewStatus, row.outcome, row.failureCount.toLong(),
            ),
        )
    }

    private fun SupportSQLiteDatabase.reviewRow(id: Long): Row {
        return query(
            "SELECT category, review_status, analysis_outcome, failure_count, confidence, " +
                "model_version, scanned_at_epoch_millis FROM scan_results WHERE media_store_id = ?",
            arrayOf<Any>(id),
        ).use { c ->
            check(c.moveToFirst()) { "missing $id" }
            Row(id, c.getString(0), c.getString(1), c.getString(2), c.getInt(3), c.getDouble(4), c.getString(5), c.getLong(6))
        }
    }

    private fun SupportSQLiteDatabase.categoryIds(id: Long): Set<String> {
        return query(
            "SELECT category_id FROM item_category WHERE media_store_id = ? AND media_type = 'Image'",
            arrayOf<Any>(id),
        ).use { c ->
            val ids = mutableSetOf<String>()
            while (c.moveToNext()) ids += c.getString(0)
            ids
        }
    }

    private fun SupportSQLiteDatabase.count(sql: String): Int {
        return query(sql).use { c ->
            check(c.moveToFirst())
            c.getInt(0)
        }
    }

    private companion object {
        const val DB_NAME = "migration-4-5"

        val ROWS = listOf(
            Row(1, "Screenshot", "Kept", "Scored", 0, 0.9, "screenshot-rules-1", 1_001),
            Row(2, "Unflagged", "Trashed", "Scored", 2, 0.1, "chat-1", 1_002),
            Row(3, "People", "Pending", "Scored", 0, 0.7, "face-v1", 1_003),
            Row(4, "Video", "Pending", "Failed", 4, 0.0, "none", 1_004),
            Row(5, "Sensitive", "Kept", "Scored", 1, 0.95, "nsfw-1", 1_005),
            Row(6, "People", "Trashed", "Scored", 0, 0.3, "face-v1", 1_006),
        )
    }
}
