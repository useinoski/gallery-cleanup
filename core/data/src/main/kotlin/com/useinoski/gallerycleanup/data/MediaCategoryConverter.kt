package com.useinoski.gallerycleanup.data

import androidx.room.TypeConverter
import com.useinoski.gallerycleanup.model.MediaCategory

/**
 * Stores [MediaCategory.id] in `item_category.category_id`.
 *
 * Room's built-in enum storage writes the constant name (`Sensitive`). This
 * table stores the id (`sensitive`). [MediaCategory.fromId] is an exact match,
 * so the name does not read back. The ordinal is not stored either.
 *
 * [fromId] returns null for an id this build does not know. That is a
 * downgrade, or an id renamed in a newer build. Callers drop the null.
 * The row stays in the table. A read does not throw, and it does not file
 * the row under a nearby category. `immodest` is a known id:
 * [MediaCategory.Immodest].
 *
 * The experimental flag is not a column. [MediaCategory.Experimental] has
 * `experimental` set. Readers use the enum after [fromId].
 */
class MediaCategoryConverter {
    @TypeConverter
    fun toId(category: MediaCategory): String = category.id

    @TypeConverter
    fun fromId(id: String): MediaCategory? = MediaCategory.fromId(id)
}
