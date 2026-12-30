package com.useinoski.gallerycleanup.model

/**
 * A review group a library file can belong to.
 *
 * A file may belong to more than one. [CategoryRule] reports every match and
 * does not pick a winner. Declaration order is the order to show the groups.
 * It is not a priority, and a second match is not dropped because a first
 * one also matched.
 *
 * Persist [id]. [fromId] reads that string back. The Kotlin [name]
 * (`Sensitive`) and the ordinal are not ids. `fromId("sensitive")` is
 * [Sensitive]. `fromId("Sensitive")` is null. Renaming a constant is not a
 * schema change. Changing an [id] is.
 *
 * [sensitive] means the review screen blurs the thumbnail. Blur when any
 * matched category has the flag, not only when it is the first match.
 * [Sensitive] and [Immodest] are both sensitive. [Sensitive] is explicit
 * nudity only. [Immodest] is immodest but not explicit: its own softer
 * review list, and it does not count toward the nudity threshold. The scan
 * still stores the two buckets as `Sensitive` and `Immodest` in `:core:data`.
 *
 * [experimental] means the label is a guess and the screen should say so.
 * Only [Experimental] is experimental. Alcohol and gambling labels are that
 * group. The scan still stores them as `AlcoholGambling`.
 *
 * How today's stored names line up. This module does not read or write them:
 *
 * - `Sensitive` → [Sensitive]
 * - `Immodest` → [Immodest]. It does not fold into [Sensitive].
 * - Historical `Screenshot` → `screenshots`.
 * - `People` → [People]. [Women] and [Men] live only in `item_category`.
 * - `Video` → [Videos]
 * - `Audio` → [Music] or [OtherAudio]. The stored row has no IS_MUSIC
 *   column, so the database alone cannot split it. The scanner reads the
 *   flag from MediaStore and writes one of the two to `item_category`.
 * - `AlcoholGambling` → [Experimental]
 * - Anime has no stored bucket of its own. It lives only in
 *   `item_category`; the scan row keeps whatever else matched, or
 *   `Unflagged`.
 * - `Unflagged` → no category here. An empty match set is not a value of
 *   this type.
 *
 * Screenshots and chat images are classified by content. Their historical
 * category IDs stay reserved for reading existing rows.
 *
 * An enum, not a sealed interface. Every category has the same three facts,
 * which is also why [MediaType] is an enum. [PermissionState] is a sealed
 * class because one state may later carry a field the others do not. An
 * enum constant cannot grow its own fields.
 *
 * No path rule and no detector lives in this module. Nothing here deletes a
 * file.
 */
enum class MediaCategory(
    val id: String,
    val sensitive: Boolean,
    val experimental: Boolean,
) {
    /**
     * Explicit nudity, from the existing NSFW detector.
     * Thumbnails are blurred. Immodest but not explicit is [Immodest],
     * and that score does not count toward this category.
     */
    Sensitive(
        id = "sensitive",
        sensitive = true,
        experimental = false,
    ),

    /**
     * Immodest but not explicit. A softer review list than [Sensitive].
     * Thumbnails are blurred, the same as [Sensitive]. Not experimental.
     * A file here is not part of the nudity threshold.
     */
    Immodest(
        id = "immodest",
        sensitive = true,
        experimental = false,
    ),

    /** Historical review category retained for stored rows. */
    @Deprecated("Content-only now. The ID stays reserved. Do not emit.")
    Screenshots(
        id = "screenshots",
        sensitive = false,
        experimental = false,
    ),

    /** Historical review category retained for stored rows. */
    @Deprecated("Content-only now. The ID stays reserved. Do not emit.")
    ChatImages(
        id = "chat-images",
        sensitive = false,
        experimental = false,
    ),

    /**
     * Files old enough to review. The window is 1, 3, 6, or 12 months, and
     * the default is 6. That choice lives on the rule in `:core:media`.
     * The rule reads a positive [MediaItemMetadata.dateTakenMillis],
     * otherwise a positive [MediaItemMetadata.dateModified], otherwise a
     * positive [MediaItemMetadata.dateAdded].
     */
    OldItems(
        id = "old-items",
        sensitive = false,
        experimental = false,
    ),

    /**
     * Music, heard by the on-device music model: audio files, and videos
     * whose sound track has music (those are also in [Videos]).
     * For an audio file the model's answer replaces the metadata guess;
     * only when it fails does `MusicOrVoiceNoteRule` in `:core:media`
     * decide from IS_MUSIC ([MediaItemMetadata.isMusic]), with voice notes
     * excluded. Every audio file is exactly one of [Music] or [OtherAudio].
     */
    Music(
        id = "music",
        sensitive = false,
        experimental = false,
    ),

    /**
     * Other audio and voice notes. The product plan calls this
     * OtherAudio/VoiceNotes: recordings, ringtones, and chat voice notes.
     * [MediaType] stays [MediaType.Audio] for both this and [Music].
     */
    OtherAudio(
        id = "other-audio",
        sensitive = false,
        experimental = false,
    ),

    /**
     * Videos a person looks through. Manual review. This is not
     * [MediaType.Video]. A video of a person can also be [People].
     */
    Videos(
        id = "videos",
        sensitive = false,
        experimental = false,
    ),

    /**
     * At least one face, from the existing face detector. Manual review.
     * The app does not guess who the person is.
     */
    People(
        id = "people",
        sensitive = false,
        experimental = false,
    ),

    /**
     * People photos where a face looks like a woman or a girl, for the
     * People filter in Settings. A subset of [People]. The app only guesses
     * from the face; it does not try to tell who the person is. Hidden until
     * the user picks this filter. Thumbnails are not blurred.
     */
    Women(
        id = "women",
        sensitive = false,
        experimental = false,
    ),

    /**
     * People photos where a face looks like a man or a boy. The other half
     * of the People filter; see [Women]. A photo of a man and a woman is in
     * both lists.
     */
    Men(
        id = "men",
        sensitive = false,
        experimental = false,
    ),

    /**
     * Alcohol or gambling, from the existing image-label detector.
     * Experimental, so expect misses. Thumbnails are not blurred.
     */
    Experimental(
        id = "experimental",
        sensitive = false,
        experimental = true,
    ),

    /**
     * Anime, cartoon, or other drawn-style pictures, from the on-device
     * anime-or-real classifier. Manual review. Thumbnails are not blurred.
     * Not experimental: the model was trained for this one question. It
     * reads drawing style, so a 3D render or a drawn ad can land here too.
     */
    Anime(
        id = "anime",
        sensitive = false,
        experimental = false,
    );

    companion object {
        /**
         * The category stored under [id], or null when this version has no
         * such id.
         *
         * The match is case-sensitive. `chat_images` also resolves to the
         * historical category stored as `chat-images`. Null means the string is not a
         * known id. It does not mean the file was scanned and nothing
         * matched. Callers keep a row with an unknown id out of the review
         * groups rather than filing it under a nearby category.
         */
        fun fromId(id: String): MediaCategory? {
            val storedId = if (id == "chat_images") "chat-images" else id
            return entries.find { category -> category.id == storedId }
        }
    }
}
