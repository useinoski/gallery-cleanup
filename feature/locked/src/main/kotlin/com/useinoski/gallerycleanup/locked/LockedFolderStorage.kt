package com.useinoski.gallerycleanup.locked

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The one [LockedVault] for this process, behind one [Mutex].
 *
 * [LockedVault] is not thread-safe. The review screen (copying files in) and
 * the locked folder screen (listing, deleting, moving out) both go through
 * [withVault], so two of them never touch the folder at the same time. The
 * mutex is a coroutine lock: a waiting caller suspends instead of blocking
 * a thread, like a Java `ReentrantLock` that gives its thread back while it
 * waits. It is not reentrant, so [withVault] must not call itself.
 */
object LockedFolderStorage {
    private val mutex = Mutex()

    @Volatile
    private var vault: LockedVault? = null

    /**
     * Staged ids whose batch is still on its way through the review screen
     * (copied, delete dialog not answered yet). Recovery leaves them alone.
     * Only read or changed inside [withVault], so the mutex guards it.
     *
     * After process death this set starts empty. The review screen then
     * gets the dialog result straight away when the activity comes back,
     * before the user can reach the locked folder.
     */
    internal val inFlight: MutableSet<String> = HashSet()

    private fun vault(context: Context): LockedVault {
        vault?.let { return it }
        return synchronized(this) {
            vault ?: LockedVault(File(context.applicationContext.noBackupFilesDir, FOLDER)).also { vault = it }
        }
    }

    /** Runs [block] on [Dispatchers.IO] with the folder to itself. */
    suspend fun <T> withVault(context: Context, block: (LockedVault) -> T): T {
        val folder = vault(context)
        return withContext(Dispatchers.IO) {
            mutex.withLock { block(folder) }
        }
    }

    /**
     * Where [entry]'s bytes are. Only a path: reading the file needs no lock,
     * because a committed data file is never rewritten, only deleted.
     */
    fun dataFile(context: Context, entry: LockedEntry): File = vault(context).dataFile(entry)

    private const val FOLDER = "locked_folder"
}

/**
 * The review screen's side of the locked folder: copy into staging, then
 * commit or discard once the system delete dialog has answered. See
 * [LockedVault] for why it is two steps.
 */
class LockedFolderImporter(context: Context) {
    private val appContext = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver

    /**
     * Copies the file behind [contentUri] into staging and returns the staged
     * id. Throws if the file cannot be read or the disk is full; nothing is
     * left behind then.
     */
    suspend fun stage(contentUri: String, type: MediaType): String {
        val uri = Uri.parse(contentUri)
        return LockedFolderStorage.withVault(appContext) { vault ->
            val source = readLockSource(resolver, uri, type)
            val id = vault.stage(source) { out ->
                val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open $contentUri")
                input.use { it.copyTo(out, BUFFER) }
            }.id
            LockedFolderStorage.inFlight += id
            id
        }
    }

    suspend fun commit(ids: List<String>) {
        LockedFolderStorage.withVault(appContext) { vault ->
            // A failed commit leaves the ids out of inFlight on purpose: the
            // originals are gone, so recovery commits what is still staged.
            LockedFolderStorage.inFlight -= ids.toSet()
            vault.commit(ids)
        }
    }

    suspend fun discard(ids: List<String>) {
        LockedFolderStorage.withVault(appContext) { vault ->
            LockedFolderStorage.inFlight -= ids.toSet()
            vault.discard(ids)
        }
    }
}

/**
 * Reads display name, MIME type, folder and date taken for [uri].
 * A missing row still gives a usable [LockSource]: the copy itself is what
 * matters, and Move out falls back to a default folder.
 */
internal fun readLockSource(resolver: ContentResolver, uri: Uri, type: MediaType): LockSource {
    val projection = buildList {
        add(MediaStore.MediaColumns.DISPLAY_NAME)
        add(MediaStore.MediaColumns.MIME_TYPE)
        add(MediaStore.MediaColumns.RELATIVE_PATH)
        if (type != MediaType.Audio) add(MediaStore.MediaColumns.DATE_TAKEN)
    }.toTypedArray()
    var name: String? = null
    var mime: String? = null
    var path: String? = null
    var taken: Long? = null
    resolver.query(uri, projection, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            name = cursor.getString(0)
            mime = cursor.getString(1)
            path = cursor.getString(2)
            if (projection.size > 3 && !cursor.isNull(3)) taken = cursor.getLong(3)
        }
    }
    return LockSource(
        mediaType = type,
        displayName = name?.takeIf { it.isNotBlank() } ?: defaultName(type, uri),
        mimeType = mime,
        relativePath = path,
        dateTakenMillis = taken?.takeIf { it > 0L },
        sourceUri = uri.toString(),
    )
}

private fun defaultName(type: MediaType, uri: Uri): String {
    val id = uri.lastPathSegment ?: "item"
    return when (type) {
        MediaType.Image -> "image_$id.jpg"
        MediaType.Video -> "video_$id.mp4"
        MediaType.Audio -> "audio_$id"
    }
}

/**
 * For each URI, whether MediaStore still has the row. One small query per
 * URI: recovery only ever sees the few entries a crash left behind. A query
 * that throws or returns no cursor is [OriginalPresence.Unknown], so a copy
 * is never discarded on a guess.
 */
internal fun originalPresence(resolver: ContentResolver, uris: List<String>): Map<String, OriginalPresence> =
    uris.associateWith { text ->
        try {
            resolver.query(Uri.parse(text), arrayOf(MediaStore.MediaColumns._ID), null, null, null)
                ?.use { cursor -> if (cursor.count > 0) OriginalPresence.Present else OriginalPresence.Gone }
                ?: OriginalPresence.Unknown
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            OriginalPresence.Unknown
        }
    }

/**
 * Puts [entry] back into the shared gallery as a new MediaStore file, then
 * deletes it from the locked folder. Throws if any step fails; the locked
 * copy is only deleted after the new file is complete.
 *
 * The file goes back to its original folder when Android allows this app to
 * write there (DCIM, Pictures, Movies, Music and so on). A folder that
 * belongs to another app, such as WhatsApp's, is refused; then the file
 * goes to `Pictures/Gallery Cleanup`, `Movies/Gallery Cleanup` or
 * `Music/Gallery Cleanup`. `IS_PENDING` hides the new row from other apps
 * until the bytes are written, and a failed write removes the row again.
 * Inserting a file this app creates needs no permission and no dialog.
 */
internal fun moveOutToGallery(resolver: ContentResolver, vault: LockedVault, entry: LockedEntry) {
    val collection = when (entry.mediaType) {
        MediaType.Image -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        MediaType.Video -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        MediaType.Audio -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }
    val original = entry.relativePath?.takeIf { it.isNotBlank() }
    val inserted = original?.let { path -> tryInsert(resolver, collection, entry, path) }
        ?: tryInsert(resolver, collection, entry, fallbackFolder(entry.mediaType))
        ?: throw IOException("MediaStore refused ${entry.displayName}")
    try {
        val output = resolver.openOutputStream(inserted, "w") ?: throw IOException("Cannot write ${entry.displayName}")
        output.use { out -> vault.dataFile(entry).inputStream().use { input -> input.copyTo(out, BUFFER) } }
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        resolver.update(inserted, done, null, null)
    } catch (failure: Throwable) {
        try {
            resolver.delete(inserted, null, null)
        } catch (_: Exception) {
            // The pending row is hidden and MediaStore cleans up pending
            // rows after a week. The locked copy is still intact.
        }
        throw failure
    }
    vault.delete(listOf(entry.id))
}

private fun tryInsert(resolver: ContentResolver, collection: Uri, entry: LockedEntry, folder: String): Uri? {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, entry.displayName)
        entry.mimeType?.let { put(MediaStore.MediaColumns.MIME_TYPE, it) }
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
        if (entry.mediaType != MediaType.Audio) {
            entry.dateTakenMillis?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
        }
    }
    return try {
        resolver.insert(collection, values)
    } catch (_: IllegalArgumentException) {
        // A folder this app may not write to, or a MIME type that does not
        // fit the collection. The caller tries the fallback folder.
        null
    } catch (_: SecurityException) {
        null
    }
}

internal fun fallbackFolder(type: MediaType): String = when (type) {
    MediaType.Image -> "Pictures/Gallery Cleanup/"
    MediaType.Video -> "Movies/Gallery Cleanup/"
    MediaType.Audio -> "Music/Gallery Cleanup/"
}

private const val BUFFER = 64 * 1024
