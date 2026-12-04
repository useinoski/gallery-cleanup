package com.useinoski.gallerycleanup.locked

import android.graphics.Bitmap
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Long side of a photo in the viewer. Enough for a phone screen, small enough to decode fast. */
private const val VIEWER_MAX_EDGE_PX = 2048

/**
 * Everything the locked folder draws. Every event is a parameter, so tests
 * render each state without a screen lock or files.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LockedFolderScreen(
    state: LockedUiState,
    secure: Boolean,
    selection: Set<String>,
    viewing: LockedEntry?,
    busy: Boolean,
    notice: LockedNotice?,
    thumbnails: LockedThumbnailLoader,
    fileFor: (LockedEntry) -> File,
    onBack: () -> Unit,
    onUnlock: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onOpen: (LockedEntry) -> Unit = {},
    onCloseViewer: () -> Unit = {},
    onStartSelection: (LockedEntry) -> Unit = {},
    onToggleSelection: (LockedEntry) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    onMoveOut: () -> Unit = {},
    onDelete: () -> Unit = {},
    onDismissNotice: () -> Unit = {},
) {
    if (viewing != null && state is LockedUiState.Items) {
        LockedViewer(entry = viewing, file = fileFor(viewing), onClose = onCloseViewer)
        return
    }
    val items = (state as? LockedUiState.Items)?.entries.orEmpty()
    val selected = selection.intersect(items.map { it.id }.toSet())
    val selecting = selected.isNotEmpty()
    var confirmDelete by remember { mutableStateOf(false) }
    val title = when {
        selecting -> stringResource(R.string.locked_selected, selected.size)
        state is LockedUiState.Items -> stringResource(R.string.locked_title_count, items.size)
        else -> stringResource(R.string.locked_title)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    NoticeSnackbar(notice, snackbarHostState, onDismissNotice)
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(text = title, modifier = Modifier.semantics { heading() }) },
                    navigationIcon = {
                        TextButton(onClick = onBack) { Text(stringResource(R.string.locked_back)) }
                    },
                )
                if (selecting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(onClick = onSelectAll) { Text(stringResource(R.string.locked_select_all)) }
                        TextButton(onClick = onClearSelection) { Text(stringResource(R.string.locked_clear)) }
                        TextButton(onClick = { confirmDelete = true }, enabled = !busy) {
                            Text(stringResource(R.string.locked_delete))
                        }
                        Button(onClick = onMoveOut, enabled = !busy) {
                            Text(stringResource(R.string.locked_move_out))
                        }
                    }
                }
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
    ) { padding ->
        val body = Modifier.fillMaxSize().padding(padding)
        when (state) {
            LockedUiState.Locked -> LockedGate(body, secure, onUnlock, onOpenSecuritySettings)
            LockedUiState.Loading -> Column(body.padding(24.dp), verticalArrangement = Arrangement.Center) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.locked_loading),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            LockedUiState.Empty -> Column(
                modifier = body.padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.locked_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.locked_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            is LockedUiState.Items -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = body,
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = state.entries, key = { entry -> entry.id }) { entry ->
                    val isSelected = entry.id in selected
                    LockedCell(
                        entry = entry,
                        selected = isSelected,
                        loader = thumbnails,
                        onClick = {
                            if (selecting) onToggleSelection(entry) else onOpen(entry)
                        },
                        onLongClick = { onStartSelection(entry) },
                    )
                }
            }
        }
    }
    if (confirmDelete && selecting) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.locked_delete_title, selected.size)) },
            text = { Text(stringResource(R.string.locked_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(stringResource(R.string.locked_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.locked_cancel)) }
            },
        )
    }
}

@Composable
private fun LockedGate(
    modifier: Modifier,
    secure: Boolean,
    onUnlock: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.locked_about),
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.locked_warning),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        if (secure) {
            Button(onClick = onUnlock, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.locked_unlock))
            }
        } else {
            Text(
                text = stringResource(R.string.locked_no_screen_lock),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onOpenSecuritySettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.locked_open_security_settings))
            }
        }
    }
}

@Composable
private fun LockedCell(
    entry: LockedEntry,
    selected: Boolean,
    loader: LockedThumbnailLoader,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val density = LocalDensity.current
    val sizePx = with(density) { 160.dp.roundToPx() }
    val bitmap by produceState<Bitmap?>(initialValue = null, entry.id, sizePx) {
        value = loader.load(entry, sizePx)
    }
    val label = when (entry.mediaType) {
        MediaType.Image -> stringResource(R.string.locked_item_photo, entry.displayName)
        MediaType.Video -> stringResource(R.string.locked_item_video, entry.displayName)
        MediaType.Audio -> stringResource(R.string.locked_item_audio, entry.displayName)
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier,
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .testTag("locked-item-${entry.id}"),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (entry.mediaType != MediaType.Image) {
            Text(
                text = stringResource(
                    if (entry.mediaType == MediaType.Video) R.string.locked_video_badge else R.string.locked_audio_badge,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (selected) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            )
        }
    }
}

/**
 * One file, full screen. Photos are decoded at screen size. Video and
 * audio play in a [VideoView] that reads the app's own file by path; the
 * file is never handed to another app.
 */
@Composable
private fun LockedViewer(entry: LockedEntry, file: File, onClose: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (entry.mediaType == MediaType.Image) {
            val bitmap by produceState<Bitmap?>(initialValue = null, entry.id) {
                value = withContext(Dispatchers.IO) {
                    decodeLocked(file, entry.mediaType, VIEWER_MAX_EDGE_PX)
                }
            }
            val image = bitmap
            if (image != null) {
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = entry.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize().padding(top = 56.dp),
                factory = { context ->
                    VideoView(context).apply {
                        val controls = MediaController(context)
                        controls.setAnchorView(this)
                        setMediaController(controls)
                        setVideoPath(file.absolutePath)
                        setOnPreparedListener { start() }
                    }
                },
                onRelease = { view -> view.stopPlayback() },
            )
        }
        TextButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        ) {
            Text(stringResource(R.string.locked_close), color = Color.White)
        }
    }
}

@Composable
private fun NoticeSnackbar(
    notice: LockedNotice?,
    hostState: SnackbarHostState,
    onDismiss: () -> Unit,
) {
    val message = when (notice) {
        is LockedNotice.MovedOut -> stringResource(R.string.locked_moved_out, notice.count)
        is LockedNotice.MoveOutFailed -> stringResource(R.string.locked_move_out_failed, notice.moved, notice.failed)
        is LockedNotice.Deleted -> stringResource(R.string.locked_deleted, notice.count)
        LockedNotice.DeleteFailed -> stringResource(R.string.locked_delete_failed)
        LockedNotice.LoadFailed -> stringResource(R.string.locked_load_failed)
        null -> null
    }
    LaunchedEffect(notice) {
        val text = message ?: return@LaunchedEffect
        hostState.showSnackbar(message = text, duration = SnackbarDuration.Long)
        onDismiss()
    }
}
