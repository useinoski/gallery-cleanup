package com.useinoski.gallerycleanup.media

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Only asked for on API 31+, see audioFactsColumns.
@SuppressLint("InlinedApi")
internal const val COL_RECORDING = MediaStore.Audio.Media.IS_RECORDING

/** Ids per `IN (...)` query. SQLite caps a statement's terms well above this. */
internal const val AUDIO_FACTS_CHUNK = 900

/**
 * One query per chunk of at most [AUDIO_FACTS_CHUNK] ids, with the ids
 * inlined. They are longs from MediaStore, not user text. Duplicates and
 * negative ids are dropped. Ids are sorted so the text is stable in tests.
 */
internal fun audioFactsSelections(ids: Collection<Long>): List<String> =
    ids.asSequence()
        .filter { id -> id >= 0 }
        .distinct()
        .sorted()
        .chunked(AUDIO_FACTS_CHUNK)
        .map { chunk -> "$COL_ID IN (${chunk.joinToString(separator = ",")})" }
        .toList()

/** `IS_RECORDING` exists from Android 12 (API 31). Asking for it on 11 throws. */
internal fun audioFactsColumns(sdkInt: Int): Array<String> =
    if (sdkInt >= Build.VERSION_CODES.S) {
        arrayOf(COL_ID, COL_MUSIC, COL_RECORDING)
    } else {
        arrayOf(COL_ID, COL_MUSIC)
    }

/**
 * Reads IS_MUSIC (and IS_RECORDING on Android 12+) from the audio
 * collection, off the main thread. A null cursor counts as no rows.
 */
class MediaStoreAudioFacts(
    private val contentResolver: ContentResolver,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AudioFactsSource {
    override suspend fun facts(ids: Collection<Long>): Map<Long, AudioFacts> {
        if (ids.isEmpty()) return emptyMap()
        return withContext(ioDispatcher) {
            val uri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val columns = audioFactsColumns(sdkInt)
            val found = HashMap<Long, AudioFacts>(ids.size)
            for (selection in audioFactsSelections(ids)) {
                val args = Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                }
                contentResolver.query(uri, columns, args, null)?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(COL_ID)
                    val musicColumn = cursor.getColumnIndexOrThrow(COL_MUSIC)
                    val recordingColumn = cursor.getColumnIndex(COL_RECORDING)
                    while (cursor.moveToNext()) {
                        found[cursor.getLong(idColumn)] = AudioFacts(
                            isMusic = cursor.getInt(musicColumn) != 0,
                            isRecording = recordingColumn >= 0 && cursor.getInt(recordingColumn) != 0,
                        )
                    }
                }
            }
            found
        }
    }
}
