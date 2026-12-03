package com.useinoski.gallerycleanup.scan

import android.content.ContentResolver
import android.os.Bundle
import android.provider.MediaStore
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Most ids in one `_ID IN (...)` query. SQLite allows ~999 bind variables. */
internal const val SYSTEM_TRASH_ID_CHUNK = 900

/**
 * Answers which of [keys] are in the system trash right now (`IS_TRASHED = 1`).
 *
 * The batch observer asks this before it returns a Trashed row to Pending.
 * A scan page is read from MediaStore first and handled a little later. If
 * the user trashes one of its files in between, the review row is already
 * Trashed when the page arrives, and without this check the page would put
 * it back to Pending. `fun interface` is a Java functional interface, so
 * tests pass `SystemTrash { keys -> ... }`.
 */
internal fun interface SystemTrash {
    suspend fun trashed(keys: Collection<MediaKey>): Set<MediaKey>

    companion object {
        /** Nothing is in the trash. Tests that do not care about the overlap use it. */
        val NONE = SystemTrash { emptySet() }
    }
}

/**
 * `_id IN (?,?,...)` with one placeholder per id, and the ids as strings.
 * Pure, so a JVM test can check it. Ids are bound, never pasted into the SQL.
 */
internal fun trashedSelection(ids: List<Long>): Pair<String, Array<String>> =
    "${MediaStore.MediaColumns._ID} IN (${ids.joinToString(",") { "?" }})" to
        Array(ids.size) { index -> ids[index].toString() }

/**
 * Groups [keys] by type and splits each group into chunks of [chunkSize] ids.
 * [query] gets one type and one chunk, and returns the ids that are trashed.
 */
internal suspend fun trashedByChunks(
    keys: Collection<MediaKey>,
    chunkSize: Int = SYSTEM_TRASH_ID_CHUNK,
    query: suspend (type: MediaType, ids: List<Long>) -> Set<Long>,
): Set<MediaKey> {
    val found = HashSet<MediaKey>()
    keys.groupBy { key -> key.type }.forEach { (type, grouped) ->
        grouped.map { key -> key.id }.distinct().chunked(chunkSize).forEach { ids ->
            query(type, ids).forEach { id -> found += MediaKey(type = type, id = id) }
        }
    }
    return found
}

/**
 * The real [SystemTrash]. A normal query never returns a trashed file, so
 * this one asks with `QUERY_ARG_MATCH_TRASHED = MATCH_ONLY` (API 30, the
 * app's minimum). One query per media type and chunk of ids, on
 * [Dispatchers.IO]. A null cursor means nothing was found.
 */
internal class MediaStoreSystemTrash(
    private val resolver: ContentResolver,
) : SystemTrash {
    override suspend fun trashed(keys: Collection<MediaKey>): Set<MediaKey> {
        if (keys.isEmpty()) return emptySet()
        return withContext(Dispatchers.IO) {
            trashedByChunks(keys) { type, ids -> queryTrashed(type, ids) }
        }
    }

    private fun queryTrashed(type: MediaType, ids: List<Long>): Set<Long> {
        val (selection, args) = trashedSelection(ids)
        val extras = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        resolver.query(collectionUri(type), projection, extras, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val found = HashSet<Long>(cursor.count)
            while (cursor.moveToNext()) found += cursor.getLong(idColumn)
            return found
        }
        return emptySet()
    }

    private fun collectionUri(type: MediaType) = when (type) {
        MediaType.Image -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        MediaType.Video -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        MediaType.Audio -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    }
}
