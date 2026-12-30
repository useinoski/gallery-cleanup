package com.useinoski.gallerycleanup.review

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What tells one audio file from another. There is no picture to show, so
 * the user decides from these. A null or zero field is left out.
 */
internal data class AudioDetails(
    val name: String,
    val durationMillis: Long? = null,
    val sizeBytes: Long? = null,
    val dateAddedSeconds: Long? = null,
)

/** Reads one file's [AudioDetails]. Null when the file is gone or cannot be read. */
internal fun interface AudioDetailsLoader {
    suspend fun load(contentUri: String): AudioDetails?
}

internal class ContentResolverAudioDetailsLoader(
    private val resolver: ContentResolver,
) : AudioDetailsLoader {
    override suspend fun load(contentUri: String): AudioDetails? = withContext(Dispatchers.IO) {
        try {
            resolver.query(Uri.parse(contentUri), COLUMNS, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val name = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: return@use null
                AudioDetails(
                    name = name,
                    durationMillis = cursor.getLong(1),
                    sizeBytes = cursor.getLong(2),
                    dateAddedSeconds = cursor.getLong(3),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        val COLUMNS = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
        )
    }
}

/** "0:05 · 53 kB · Dec 30, 2026", without the parts that are missing. */
internal fun AudioDetails.summary(context: Context): String = listOfNotNull(
    durationMillis?.takeIf { it > 0 }?.let { millis ->
        // A clip shorter than a second is not "00:00".
        DateUtils.formatElapsedTime((millis / 1_000).coerceAtLeast(1))
    },
    sizeBytes?.takeIf { it > 0 }?.let { bytes -> Formatter.formatShortFileSize(context, bytes) },
    dateAddedSeconds?.takeIf { it > 0 }?.let { seconds ->
        DateUtils.formatDateTime(
            context,
            seconds * 1_000,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH,
        )
    },
).joinToString(separator = " · ")

/** Loads once per file. Null while loading, and when the file cannot be read. */
@Composable
internal fun rememberAudioDetails(contentUri: String, loader: AudioDetailsLoader): AudioDetails? {
    val details by produceState<AudioDetails?>(initialValue = null, contentUri, loader) {
        value = null
        value = loader.load(contentUri)
    }
    return details
}

/**
 * One audio file in the grid, as a full-width row: a file name does not fit a
 * photo cell. Long-press and tap work as on [ReviewThumbnail]. A tap outside
 * selection does nothing; the play button works in both modes.
 */
@Composable
internal fun AudioRow(
    item: ReviewItem,
    selected: Boolean,
    selectionMode: Boolean,
    loader: AudioDetailsLoader,
    playback: AudioPlayback,
    onTogglePlay: () -> Unit,
    onToggleSelection: () -> Unit,
    onStartSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val details = rememberAudioDetails(item.contentUri, loader)
    val shape = RoundedCornerShape(12.dp)
    val clickLabel = if (selectionMode) {
        stringResource(if (selected) R.string.review_deselect else R.string.review_select)
    } else {
        null
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .then(
                if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier,
            )
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag(item.testTag)
            .semantics { if (selectionMode) this.selected = selected }
            .combinedClickable(
                onClickLabel = clickLabel,
                onLongClickLabel = stringResource(R.string.review_select),
                onClick = { if (selectionMode) onToggleSelection() },
                onLongClick = onStartSelection,
            )
            .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PlayButton(playing = playback.playing == item.contentUri, onClick = onTogglePlay)
        Column(Modifier.weight(1f)) {
            Text(
                text = details?.name ?: stringResource(R.string.review_card_audio),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            AudioSummary(details, failed = playback.failed == item.contentUri)
        }
        if (selected) SelectedCheck(item)
    }
}

/** Play, or Stop while [playing]. */
@Composable
internal fun PlayButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledIconButton(onClick = onClick, modifier = modifier) {
        Icon(
            painter = painterResource(if (playing) R.drawable.ic_review_stop else R.drawable.ic_review_play),
            contentDescription = stringResource(if (playing) R.string.review_audio_stop else R.string.review_audio_play),
        )
    }
}

/**
 * The second line under a file name, or that it could not be played.
 * Nothing when there is nothing to say.
 */
@Composable
internal fun AudioSummary(details: AudioDetails?, failed: Boolean, modifier: Modifier = Modifier) {
    if (failed) {
        Text(
            text = stringResource(R.string.review_audio_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = modifier,
        )
        return
    }
    val summary = details?.summary(LocalContext.current).orEmpty()
    if (summary.isEmpty()) return
    Text(
        text = summary,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
