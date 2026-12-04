package com.useinoski.gallerycleanup.media.category

import com.useinoski.gallerycleanup.model.CategoryRule
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaItemMetadata
import java.time.Clock

/**
 * Every [rules] match, as one set.
 *
 * A rule that returns an empty set does not remove another rule's match.
 * The same category from two rules appears once. The list is copied, so a
 * caller who keeps the list and edits it does not change this rule.
 *
 * The scanner uses [standardCategoryRules] to find metadata matches for
 * the `item_category` table.
 */
class CompositeCategoryRule(
    rules: List<CategoryRule>,
) : CategoryRule {
    private val rules: List<CategoryRule> = rules.toList()

    override fun categorize(item: MediaItemMetadata): Set<MediaCategory> {
        val matches = LinkedHashSet<MediaCategory>()
        for (rule in rules) {
            matches.addAll(rule.categorize(item))
        }
        return matches
    }
}

/**
 * Metadata rules used by the scanner. Age applies to all supported media.
 * [MusicOrVoiceNoteRule] files every audio item as Music or OtherAudio.
 *
 * [oldItemMonths] defaults to six. [clock] decides "today" for the old-item
 * rule. Pass [Clock.fixed] from a test.
 */
fun standardCategoryRules(
    clock: Clock,
    oldItemMonths: OldItemMonths = OldItemMonths.Six,
): CategoryRule = CompositeCategoryRule(
    listOf(
        OldItemRule(clock = clock, months = oldItemMonths),
        MusicOrVoiceNoteRule,
    ),
)
