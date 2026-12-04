package com.useinoski.gallerycleanup.settings

import com.useinoski.gallerycleanup.model.MediaCategory

/**
 * What the settings screen changes.
 *
 * A hidden category is still scanned and stored. Turning it off only hides
 * its Home tile and its review list, so turning it back on shows the list
 * again at once, without a rescan.
 *
 * [nudityStrictness] is what the next scan uses. [scoredNudityStrictness] is
 * what the stored rows were scored with. They differ after the user changes
 * the setting and until a scan finishes its rescore pass. Neither is a
 * permission or a scan result.
 */
interface ReviewSettingsStore {
    fun hiddenCategories(): Set<MediaCategory>
    fun setCategoryShown(category: MediaCategory, shown: Boolean)

    fun nudityStrictness(): NudityStrictness
    fun setNudityStrictness(strictness: NudityStrictness)

    fun scoredNudityStrictness(): NudityStrictness
    fun markNudityStrictnessScored(strictness: NudityStrictness)
}

/** Nothing persisted. For previews and for callers that have no preferences. */
class MemoryReviewSettings(
    hidden: Set<MediaCategory> = emptySet(),
    private var strictness: NudityStrictness = NudityStrictness.DEFAULT,
    private var scored: NudityStrictness = NudityStrictness.DEFAULT,
) : ReviewSettingsStore {
    private var hidden: Set<MediaCategory> = hidden

    override fun hiddenCategories(): Set<MediaCategory> = hidden

    override fun setCategoryShown(category: MediaCategory, shown: Boolean) {
        hidden = if (shown) hidden - category else hidden + category
    }

    override fun nudityStrictness(): NudityStrictness = strictness

    override fun setNudityStrictness(strictness: NudityStrictness) {
        this.strictness = strictness
    }

    override fun scoredNudityStrictness(): NudityStrictness = scored

    override fun markNudityStrictnessScored(strictness: NudityStrictness) {
        scored = strictness
    }
}
