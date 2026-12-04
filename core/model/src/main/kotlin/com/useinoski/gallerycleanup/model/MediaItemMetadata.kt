package com.useinoski.gallerycleanup.model

/**
 * The facts a [CategoryRule] may read.
 *
 * This is not [MediaItem]. The scan already stores that type, and it has no
 * separate display name, no date taken, no duration, and no IS_MUSIC flag.
 * Those stay off [MediaItem] so the `media_item` table does not grow columns
 * for a rule that can read them while it scans. A later scan copies this
 * value off the MediaStore row and passes it to the rule. It does not have
 * to be written down.
 *
 * No Android type appears here. There is no `Uri`, no `ContentResolver`, and
 * no `Bitmap`, so this module stays plain Kotlin.
 *
 * Units are the ones MediaStore uses. [MediaItem] already uses the same
 * units for the fields the two types share.
 *
 * [type] is the collection the row came from. [mimeType] is sometimes null,
 * so a rule does not have to guess video from a missing type string.
 *
 * [relativePath] is the MediaStore folder, such as `DCIM/Camera/` or
 * `Screenshots/`. The store often keeps the trailing slash. It is not an
 * absolute filesystem path. [displayName] is the file name, such as
 * `IMG_001.jpg`. [MediaItem.path] is those two joined, with the slash
 * trimmed. They are split here so a folder rule does not have to parse the
 * file name back out.
 *
 * [dateAdded] is seconds since the Unix epoch, the same unit as
 * [MediaItem.dateAdded]. [dateModified] is MediaStore `DATE_MODIFIED`, also
 * seconds. Null when the scan did not copy that column. `0` is not a real
 * modification time.
 *
 * [dateTakenMillis] is milliseconds, which is what `DATE_TAKEN` stores.
 * Null when the row has no date taken. `0` is missing, the same as null.
 * A negative number is a broken timestamp. This type does not reject it,
 * because the value came from the file. The old-item rule treats null, `0`,
 * and a negative taken date as missing and then tries [dateModified], then
 * [dateAdded].
 *
 * [durationMillis] is milliseconds. Null for a still image and for any row
 * that does not report a duration. [size] is bytes, the same unit as
 * [MediaItem.size].
 *
 * [isMusic] is `IS_MUSIC`. True only when the store set that flag. False for
 * other audio the store does not call music, and for images and videos,
 * which have no such column. The flag alone does not make a file
 * [MediaCategory.Music]: voice notes are excluded from that category even
 * when the flag is set. `MusicOrVoiceNoteRule` in `:core:media` applies that
 * exclusion.
 *
 * [isRecording] is `IS_RECORDING` (Android 12 and later). True when the store
 * says a recorder app made the file. False on Android 11, which has no such
 * column, and for images and videos. A recording is a voice note.
 */
data class MediaItemMetadata(
    val type: MediaType,
    val relativePath: String?,
    val displayName: String?,
    val mimeType: String?,
    val dateTakenMillis: Long?,
    val dateAdded: Long,
    val dateModified: Long? = null,
    val durationMillis: Long?,
    val isMusic: Boolean,
    val size: Long,
    val isRecording: Boolean = false,
)
