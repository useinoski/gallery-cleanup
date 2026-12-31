package com.useinoski.gallerycleanup.ui.home

import com.useinoski.gallerycleanup.model.MediaCategory

/**
 * The review lists Home shows a tile for, in the order shown.
 *
 * A list holds only what a check found. [MediaCategory.OtherAudio] is every
 * audio file without music (voice notes, recordings, Quran), so it is not a
 * list. Neither are screenshots and chat images. Old items has no Home tile
 * yet. Women and Men are the People
 * filter's lists; they stay hidden until the user picks that filter
 * ([com.useinoski.gallerycleanup.settings.PeopleFilter]).
 */
internal val homeTiles: List<MediaCategory> = listOf(
    MediaCategory.Sensitive,
    MediaCategory.Immodest,
    MediaCategory.Experimental,
    MediaCategory.Anime,
    MediaCategory.People,
    MediaCategory.Women,
    MediaCategory.Men,
    MediaCategory.Videos,
    MediaCategory.Music,
)

/**
 * How many items are still waiting for a decision in each of [homeTiles].
 *
 * Every tile is present, including those with a count of zero. The counts
 * come from the same `item_category` rows the review list reads, so a tile
 * and the list it opens agree. An item in two lists (a video with music)
 * counts in both.
 */
data class HomeTileCounts(
    val pending: Map<MediaCategory, Int>,
) {
    init {
        val missing = homeTiles.filter { tile -> tile !in pending }
        require(missing.isEmpty()) { "Missing counts for $missing." }
    }

    operator fun get(category: MediaCategory): Int = pending.getValue(category)

    /** The sum over [tiles]. */
    fun totalIn(tiles: Collection<MediaCategory>): Int = tiles.sumOf { tile -> pending.getValue(tile) }

    /**
     * The list to offer after [current]: the next one in [tiles] with items to
     * clear, starting again at the top after the last. Null when none is left.
     */
    fun nextToClear(current: MediaCategory, tiles: List<MediaCategory>): MediaCategory? {
        val at = tiles.indexOf(current)
        return (tiles.drop(at + 1) + tiles.take(at.coerceAtLeast(0))).firstOrNull { tile -> this[tile] > 0 }
    }
}
