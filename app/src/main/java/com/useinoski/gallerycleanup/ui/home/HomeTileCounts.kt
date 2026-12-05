package com.useinoski.gallerycleanup.ui.home

import com.useinoski.gallerycleanup.model.MediaCategory

/**
 * The review lists Home shows a tile for, in the order shown.
 *
 * Audio is two tiles: [MediaCategory.Music] and [MediaCategory.OtherAudio]
 * (voice notes, recordings, ringtones). Screenshots and chat images are not
 * lists. Old items has no Home tile yet. Women and Men are the People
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
    MediaCategory.OtherAudio,
)

/**
 * How many items are still waiting for a decision in each of [homeTiles].
 *
 * Every tile is present, including those with a count of zero. The counts
 * come from the same `item_category` rows the review list reads, so a tile
 * and the list it opens agree. [flagged] is the sum over the tiles; an item
 * in two lists (a video of a person) counts in both.
 */
data class HomeTileCounts(
    val pending: Map<MediaCategory, Int>,
) {
    init {
        val missing = homeTiles.filter { tile -> tile !in pending }
        require(missing.isEmpty()) { "Missing counts for $missing." }
    }

    operator fun get(category: MediaCategory): Int = pending.getValue(category)

    val flagged: Int
        get() = homeTiles.sumOf { tile -> pending.getValue(tile) }

    /** The sum over [tiles] only, for when some lists are turned off. */
    fun flaggedIn(tiles: Collection<MediaCategory>): Int = tiles.sumOf { tile -> pending.getValue(tile) }
}
