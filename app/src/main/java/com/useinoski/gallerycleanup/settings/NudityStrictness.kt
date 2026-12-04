package com.useinoski.gallerycleanup.settings

/**
 * How readily the scan files a photo under Nudity or Suggestive.
 *
 * Persist [id]. [fromId] reads it back and returns [DEFAULT] for anything it
 * does not know, so a value written by a newer build does not crash an older
 * one. [Balanced] is the cutoff every row was scored with before this setting
 * existed. The numbers behind each level live in
 * [com.useinoski.gallerycleanup.scan.FlagPolicy], not here.
 */
enum class NudityStrictness(val id: String) {
    /** Flags fewer photos. Only clear cases. */
    Relaxed("relaxed"),

    /** The original cutoffs. */
    Balanced("balanced"),

    /** Flags more photos. Expect more false alarms. */
    Strict("strict"),
    ;

    companion object {
        val DEFAULT: NudityStrictness = Balanced

        fun fromId(id: String?): NudityStrictness =
            entries.find { level -> level.id == id } ?: DEFAULT
    }
}
