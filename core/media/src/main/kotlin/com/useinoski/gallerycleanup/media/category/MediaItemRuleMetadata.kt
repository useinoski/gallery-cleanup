package com.useinoski.gallerycleanup.media.category

import com.useinoski.gallerycleanup.model.MediaItem
import com.useinoski.gallerycleanup.model.MediaItemMetadata

/**
 * Copies the scan fields used by category rules.
 *
 * The old-item rule falls back to [MediaItem.dateAdded] until the scan query
 * carries `DATE_TAKEN`.
 */
fun MediaItem.toRuleMetadata(): MediaItemMetadata {
    val nameStart = (path?.lastIndexOf('/') ?: -1) + 1
    return MediaItemMetadata(
        type = type,
        relativePath = if (nameStart > 0) path?.substring(0, nameStart) else null,
        displayName = path?.substring(nameStart),
        mimeType = mimeType,
        dateTakenMillis = null,
        dateAdded = dateAdded,
        dateModified = null,
        durationMillis = null,
        isMusic = false,
        size = size,
    )
}
