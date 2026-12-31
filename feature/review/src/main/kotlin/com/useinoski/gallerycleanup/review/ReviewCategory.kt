package com.useinoski.gallerycleanup.review

import com.useinoski.gallerycleanup.model.MediaCategory

/**
 * What the grid needs from a category: a stable key, a title, and whether
 * the thumbnail starts hidden.
 *
 * A Kotlin `data class` writes `equals`, `hashCode`, `toString` and `copy`
 * for you, so this is a small value object without the Java boilerplate.
 *
 * [key] never changes between releases. It names the ViewModel and resets
 * the tap-to-reveal set when the user opens another category.
 *
 * [sensitive] means "blurred". The grid, the selected cell and tap-to-reveal
 * all read this one flag, so no screen code switches on a category.
 *
 * [playsVideos] puts a play button on videos. Only Music does: a video is in
 * that list for its sound, which its thumbnail does not show. In the other
 * lists a video plays from the card or the full view, once it is not blurred.
 *
 * [kept] is the page of items the user kept. There Keep becomes Put back.
 */
internal data class ReviewCategory(
    val key: String,
    val titleRes: Int,
    val sensitive: Boolean,
    val playsVideos: Boolean = false,
    val kept: Boolean = false,
)

/** The button that takes an item out of the list without removing the file. */
internal val ReviewCategory.keepLabel: Int
    get() = if (kept) R.string.review_put_back else R.string.review_keep

/** Blurring is decided per item here: kept items come from every list. */
internal val keptCategory = ReviewCategory(
    key = "kept",
    titleRes = R.string.review_category_kept,
    sensitive = false,
    kept = true,
)

/**
 * The one place this module maps [MediaCategory] onto the grid.
 *
 * `sensitive = this.sensitive` reads the enum's own flag, which is true for
 * both Sensitive and Immodest. Immodest therefore takes exactly the same
 * blur path as Sensitive. (`this.sensitive` is the enum property, not the
 * parameter being set; Kotlin names the argument on the left.)
 */
internal fun MediaCategory.toReviewCategory(): ReviewCategory = ReviewCategory(
    key = id,
    titleRes = reviewTitleRes(),
    sensitive = sensitive,
    playsVideos = this == MediaCategory.Music,
)

// The categories in hiddenFromReview keep a title only because a route can
// still name them. `when` over an enum with no `else` must cover every constant. Add a
// MediaCategory and this stops compiling until it has a title. Java's
// switch statement does not check that.
private fun MediaCategory.reviewTitleRes(): Int = when (this) {
    MediaCategory.Sensitive -> R.string.review_category_nudity
    MediaCategory.Immodest -> R.string.review_category_suggestive
    MediaCategory.Screenshots -> R.string.review_category_screenshots
    MediaCategory.ChatImages -> R.string.review_category_chat_images
    MediaCategory.OldItems -> R.string.review_category_old_items
    MediaCategory.Music -> R.string.review_category_music
    MediaCategory.OtherAudio -> R.string.review_category_other_audio
    MediaCategory.Videos -> R.string.review_category_videos
    MediaCategory.People -> R.string.review_category_people
    MediaCategory.Women -> R.string.review_category_women
    MediaCategory.Men -> R.string.review_category_men
    MediaCategory.Experimental -> R.string.review_category_experimental
    MediaCategory.Anime -> R.string.review_category_anime
}

/**
 * Screenshots and chat images are no longer lists of their own. The enum
 * constants stay (stored ids and old routes still name them), but they are
 * not offered as review lists. `:core:data` returns an empty list for both.
 *
 * Other audio is every audio file without music. Nothing flagged it, so it
 * is not offered as a list either.
 */
private val hiddenFromReview: Set<MediaCategory> =
    setOf(MediaCategory.Screenshots, MediaCategory.ChatImages, MediaCategory.OtherAudio)

/**
 * Categories in the order a list screen should show them.
 *
 * This is [MediaCategory.entries] without [hiddenFromReview]. Declaration
 * order already puts Immodest right after Sensitive. `entries` is the
 * Kotlin 1.9+ replacement for `values()`: a cached immutable list, not a
 * fresh array. `list - set` builds a new list without those elements.
 */
internal val reviewCategoryOrder: List<MediaCategory> = MediaCategory.entries - hiddenFromReview
