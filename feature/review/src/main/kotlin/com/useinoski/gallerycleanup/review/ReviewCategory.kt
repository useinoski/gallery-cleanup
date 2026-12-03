package com.useinoski.gallerycleanup.review

import com.useinoski.gallerycleanup.data.ScanCategory

/**
 * What the grid needs from a stored category: a title, and whether the
 * thumbnail starts hidden.
 *
 * [source] is still [ScanCategory]. Callers outside this module pass that
 * enum into [ReviewRoute]. This type is the only one the screen reads.
 */
internal data class ReviewCategory(
    val source: ScanCategory,
    val titleRes: Int,
    val sensitive: Boolean,
)

/**
 * Thumbnails that start hidden.
 *
 * [ScanCategory.Sensitive] is nudity / NSFW. [ScanCategory.Immodest] is
 * suggestive. Both are blurred, on a plain cell and on a selected cell.
 * Tap-to-reveal uses the same flag. This is a stopgap until the screen
 * takes [com.useinoski.gallerycleanup.model.MediaCategory], where Immodest
 * is already blurred.
 */
internal fun ScanCategory.isBlurred(): Boolean =
    this == ScanCategory.Sensitive || this == ScanCategory.Immodest

/**
 * The one place this module maps [ScanCategory] onto the grid.
 *
 * [isBlurred] is the only blur decision. The grid, the selected cell, and
 * tap-to-reveal all read [ReviewCategory.sensitive], which is that function.
 * [com.useinoski.gallerycleanup.model.MediaCategory] exists, and a later
 * change should replace this function and the parameter of [ReviewRoute].
 * This screen still takes [ScanCategory]. The grid does not switch on the
 * enum itself.
 */
internal fun ScanCategory.toReviewCategory(): ReviewCategory = ReviewCategory(
    source = this,
    titleRes = reviewTitleRes(),
    sensitive = isBlurred(),
)

private fun ScanCategory.reviewTitleRes(): Int = when (this) {
    ScanCategory.Sensitive -> R.string.review_category_nudity
    ScanCategory.Immodest -> R.string.review_category_suggestive
    ScanCategory.AlcoholGambling -> R.string.review_category_alcohol_gambling
    ScanCategory.People -> R.string.review_category_people
    ScanCategory.Screenshot -> R.string.review_category_screenshots
    ScanCategory.Video -> R.string.review_category_videos
    ScanCategory.Audio -> R.string.review_category_audio
    ScanCategory.Unflagged -> R.string.review_category_unflagged
}
