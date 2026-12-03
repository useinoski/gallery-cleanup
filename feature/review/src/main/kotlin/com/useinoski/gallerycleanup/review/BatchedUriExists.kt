package com.useinoski.gallerycleanup.review

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Most ids in one `_ID IN (...)` query. SQLite allows ~999 bind variables. */
internal const val MAX_IN_LIST = 900

/** The three MediaStore tables a content URI can point into. */
internal enum class MediaCollection(val segment: String) {
    Images("images"),
    Video("video"),
    Audio("audio"),
}

/** A parsed `content://media/external/{images|video|audio}/media/{id}`. */
internal data class ParsedMediaUri(val collection: MediaCollection, val id: Long)

private val MEDIA_URI = Regex("^content://media/external/(images|video|audio)/media/(\\d+)$")

/**
 * Pure string parsing (no `android.net.Uri`), so plain JVM tests can use it.
 * `?.let` runs the block only when the left side is not null, like a Java
 * null check. Null means "not a form we know".
 */
internal fun parseMediaUri(uri: String): ParsedMediaUri? {
    val match = MEDIA_URI.matchEntire(uri) ?: return null
    val collection = MediaCollection.entries.first { it.segment == match.groupValues[1] }
    val id = match.groupValues[2].toLongOrNull() ?: return null
    return ParsedMediaUri(collection, id)
}

/**
 * True for a URI [parseMediaUri] understands. The trash retry uses it to drop
 * links the existence check cannot judge.
 */
internal fun isMediaStoreUri(uri: String): Boolean = parseMediaUri(uri) != null

/**
 * The `WHERE` text and bind args for `_ID IN (?,?,...)`. Pure, so JVM tests can
 * check it. Ids are bound as strings, never pasted into the SQL.
 */
internal fun idInSelection(idColumn: String, ids: List<Long>): Pair<String, Array<String>> =
    "$idColumn IN (${ids.joinToString(",") { "?" }})" to Array(ids.size) { ids[it].toString() }

/**
 * Builds a [UriExists] that asks once per collection and 900-id chunk, never
 * once per file. Work runs on [dispatcher] (production: `Dispatchers.IO`), so
 * the main thread is never blocked; `withContext` switches there and back.
 *
 * [queryIds] returns the ids of [collection] that exist among `ids`, or null
 * when the provider gave no cursor. A null answer or a thrown exception counts
 * every id of that chunk as PRESENT, as does a URI that does not parse: a file
 * the provider could not answer for is never skipped. The result holds the
 * caller's original strings, never rebuilt ones.
 */
internal fun batchedUriExists(
    dispatcher: CoroutineDispatcher,
    chunkSize: Int = MAX_IN_LIST,
    queryIds: (collection: MediaCollection, ids: List<Long>) -> Set<Long>?,
): UriExists = UriExists { uris ->
    withContext(dispatcher) {
        val present = mutableSetOf<String>()
        // collection -> (id -> original strings with that id)
        val grouped = mutableMapOf<MediaCollection, MutableMap<Long, MutableList<String>>>()
        for (uri in uris) {
            val parsed = parseMediaUri(uri)
            if (parsed == null) {
                present += uri
            } else {
                grouped.getOrPut(parsed.collection) { mutableMapOf() }
                    .getOrPut(parsed.id) { mutableListOf() } += uri
            }
        }
        for ((collection, byId) in grouped) {
            for (chunk in byId.keys.toList().chunked(chunkSize)) {
                val found = try {
                    queryIds(collection, chunk)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                for (id in chunk) {
                    if (found == null || id in found) present += byId.getValue(id)
                }
            }
        }
        present
    }
}
