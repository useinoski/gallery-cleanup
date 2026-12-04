package com.useinoski.gallerycleanup.review

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The grid. [thumbnails] and [sdkInt] have defaults at the route; tests pass
 * a fake loader and an SDK level so API 30 and API 31 can both be drawn here.
 *
 * Tap-to-reveal lives in this composable, not in the ViewModel. It is
 * `remember`, not `rememberSaveable`, so it is dropped when the user leaves
 * the screen. A revealed sensitive photo is hidden again on the next visit.
 * Rotation also drops it, which keeps a revealed photo from staying on screen.
 * Selection is the opposite: the ViewModel stores it in a [androidx.lifecycle.SavedStateHandle],
 * which is the ViewModel form of `rememberSaveable`.
 *
 * A long-press starts selection. While [selectedKeys] is not empty, a tap
 * toggles the cell instead of revealing it. A selected Sensitive or Immodest
 * cell stays blurred even if it was revealed a moment ago. The thumbnail
 * asks [thumbnailPrivacy] with the selection flag, the same decision a plain
 * cell uses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewScreen(
    category: ReviewCategory,
    state: ReviewUiState,
    onBack: () -> Unit,
    thumbnails: ThumbnailLoader,
    sdkInt: Int = Build.VERSION.SDK_INT,
    selectedKeys: Set<String> = emptySet(),
    onStartSelection: (ReviewItem) -> Unit = {},
    onToggleSelection: (ReviewItem) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    onKeep: () -> Unit = {},
    onTrash: () -> Unit = {},
    onLock: (() -> Unit)? = null,
    lockCopying: LockCopying? = null,
    actionsEnabled: Boolean = true,
    keepNotice: ReviewNotice? = null,
    onUndoKeep: () -> Unit = {},
    onDismissKeepNotice: () -> Unit = {},
) {
    // remember(category) resets the set when the user opens a different
    // category without this composable leaving the tree. Leaving the tree
    // drops it either way. The set is not saved.
    var revealed by remember(category.key) { mutableStateOf(emptySet<String>()) }
    val selecting = selectedKeys.isNotEmpty()
    val name = stringResource(category.titleRes)
    val title = if (selecting) {
        stringResource(R.string.review_selected, selectedKeys.size)
    } else {
        when (state) {
            ReviewUiState.Loading -> name
            ReviewUiState.Empty -> stringResource(R.string.review_title_count, name, 0)
            is ReviewUiState.Items -> stringResource(R.string.review_title_count, name, state.items.size)
        }
    }
    var confirmLock by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    KeepSnackbar(keepNotice, snackbarHostState, onUndoKeep, onDismissKeepNotice)
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(text = title, modifier = Modifier.semantics { heading() })
                    },
                    navigationIcon = {
                        TextButton(onClick = onBack) {
                            Text(stringResource(R.string.review_back))
                        }
                    },
                )
                if (selecting) {
                    SelectionActions(
                        onSelectAll = onSelectAll,
                        onClearSelection = onClearSelection,
                        onKeep = onKeep,
                        onTrash = onTrash,
                        onLock = onLock?.let { { confirmLock = true } },
                        enabled = actionsEnabled,
                    )
                }
                if (lockCopying != null) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        LinearProgressIndicator(
                            progress = {
                                if (lockCopying.total == 0) 0f else lockCopying.done.toFloat() / lockCopying.total
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(R.string.review_lock_copying, lockCopying.done, lockCopying.total),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        },
    ) { padding ->
        when (state) {
            ReviewUiState.Loading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.review_loading),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            ReviewUiState.Empty -> Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.review_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is ReviewUiState.Items -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = state.items, key = { item -> item.stableKey }) { item ->
                    val selected = item.stableKey in selectedKeys
                    ReviewThumbnail(
                        item = item,
                        revealed = item.stableKey in revealed && !selected,
                        selected = selected,
                        selectionMode = selecting,
                        loader = thumbnails,
                        sdkInt = sdkInt,
                        onToggleReveal = {
                            revealed = if (item.stableKey in revealed) {
                                revealed - item.stableKey
                            } else {
                                revealed + item.stableKey
                            }
                        },
                        onToggleSelection = { onToggleSelection(item) },
                        onStartSelection = { onStartSelection(item) },
                    )
                }
            }
        }
    }
    if (confirmLock && onLock != null && selecting) {
        LockConfirmDialog(
            count = selectedKeys.size,
            onConfirm = {
                confirmLock = false
                onLock()
            },
            onDismiss = { confirmLock = false },
        )
    }
}

/**
 * Asks before Lock: the originals leave the gallery, and the copies live
 * only inside this app. The system's own delete dialog follows.
 */
@Composable
private fun LockConfirmDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.review_lock_title, count)) },
        text = { Text(stringResource(R.string.review_lock_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.review_lock_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.review_lock_cancel)) }
        },
    )
}

/**
 * Two rows, so the actions fit a narrow phone without scrolling: Select all
 * and Clear on top, then Trash, Lock and Keep. Lock is left out when no
 * locked folder is wired in.
 */
@Composable
private fun SelectionActions(
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onKeep: () -> Unit,
    onTrash: () -> Unit,
    onLock: (() -> Unit)?,
    enabled: Boolean,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onSelectAll) {
                Text(stringResource(R.string.review_select_all))
            }
            TextButton(onClick = onClearSelection) {
                Text(stringResource(R.string.review_clear))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onTrash, enabled = enabled) {
                Text(stringResource(R.string.review_trash))
            }
            if (onLock != null) {
                TextButton(onClick = onLock, enabled = enabled) {
                    Text(stringResource(R.string.review_lock))
                }
            }
            Button(onClick = onKeep, enabled = enabled) {
                Text(stringResource(R.string.review_keep))
            }
        }
    }
}


/**
 * Shows "N kept" until the user taps Undo or swipes the bar away.
 * A database error shows the failure text and no Undo action.
 *
 * [SnackbarDuration.Indefinite] has no timer. A short bar is easy to miss
 * after a bulk keep, and Undo would be gone with it. A new [notice] replaces
 * the previous one because [LaunchedEffect] restarts when the key changes.
 * That is why Undo covers only the latest Keep. Restarting cancels
 * [SnackbarHostState.showSnackbar]; that cancellation is not an Undo and
 * not a dismiss. An error uses [SnackbarDuration.Long] so it leaves on its own.
 */
@Composable
private fun KeepSnackbar(
    notice: ReviewNotice?,
    hostState: SnackbarHostState,
    onUndoKeep: () -> Unit,
    onDismissKeepNotice: () -> Unit,
) {
    val message = when (notice) {
        is ReviewNotice.Kept -> stringResource(R.string.review_kept, notice.count)
        ReviewNotice.KeepFailed -> stringResource(R.string.review_keep_failed)
        ReviewNotice.UndoFailed -> stringResource(R.string.review_undo_failed)
        ReviewNotice.TrashFailed -> stringResource(R.string.review_trash_failed)
        is ReviewNotice.Locked -> stringResource(R.string.review_locked, notice.count)
        ReviewNotice.LockFailed -> stringResource(R.string.review_lock_failed)
        null -> null
    }
    val undo = stringResource(R.string.review_undo)
    val offerUndo = notice is ReviewNotice.Kept
    LaunchedEffect(notice) {
        val text = message ?: return@LaunchedEffect
        val result = hostState.showSnackbar(
            message = text,
            actionLabel = if (offerUndo) undo else null,
            duration = if (offerUndo) SnackbarDuration.Indefinite else SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) onUndoKeep() else onDismissKeepNotice()
    }
}
