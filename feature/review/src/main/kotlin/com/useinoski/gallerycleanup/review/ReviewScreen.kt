package com.useinoski.gallerycleanup.review

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.useinoski.gallerycleanup.model.MediaType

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
    actionsEnabled: Boolean = true,
    keepNotice: ReviewNotice? = null,
    onUndoKeep: () -> Unit = {},
    onDismissKeepNotice: () -> Unit = {},
    initialOneAtATime: Boolean = false,
    onKeepOne: (ReviewItem) -> Unit = {},
    audioDetails: AudioDetailsLoader = AudioDetailsLoader { null },
    playback: AudioPlayback = AudioPlayback(),
    videoOutput: VideoOutput = NoVideoOutput,
    onTogglePlay: (String) -> Unit = {},
    onStopPlay: () -> Unit = {},
) {
    // One photo at a time instead of the grid. Saved, so rotation keeps the
    // mode. In this mode the selection is the pile of items picked to clear;
    // Back returns to the grid with that pile still selected.
    var oneAtATime by rememberSaveable(category.key) { mutableStateOf(initialOneAtATime) }
    // Skipped items go to the end of this visit only. Not saved.
    var skipped by remember(category.key) { mutableStateOf(emptySet<String>()) }
    // remember(category) resets the set when the user opens a different
    // category without this composable leaving the tree. Leaving the tree
    // drops it either way. The set is not saved.
    var revealed by remember(category.key) { mutableStateOf(emptySet<String>()) }
    val selecting = selectedKeys.isNotEmpty() && !oneAtATime
    val name = stringResource(category.titleRes)
    val listed = (state as? ReviewUiState.Items)?.items.orEmpty()
    val cardMode = oneAtATime && state is ReviewUiState.Items
    // Only while a card is up. With nothing left there is no grid to return
    // to, so Back leaves the screen.
    BackHandler(enabled = cardMode) { oneAtATime = false }
    val current = if (cardMode) nextCard(listed, selectedKeys, skipped) else null
    // Only a file on screen may play: the current card, or any row of the
    // grid. Skip, Keep, Clear, and leaving the card view all end here.
    val playable = if (cardMode) listOfNotNull(current) else listed
    val playingGone = playback.playing != null && playable.none { item -> item.contentUri == playback.playing }
    LaunchedEffect(playingGone) { if (playingGone) onStopPlay() }
    val title = if (cardMode) {
        name
    } else if (selecting) {
        stringResource(R.string.review_selected, selectedKeys.size)
    } else {
        when (state) {
            ReviewUiState.Loading -> name
            ReviewUiState.Empty -> stringResource(R.string.review_title_count, name, 0)
            is ReviewUiState.Items -> stringResource(R.string.review_title_count, name, state.items.size)
        }
    }
    // A phone on its side is too low for a card between two bars: the buttons
    // go beside the card instead of under it.
    val besideCard = with(LocalConfiguration.current) {
        screenWidthDp > screenHeightDp && screenHeightDp < LOW_SCREEN_DP
    }
    val cardActions: @Composable (Modifier) -> Unit = { modifier ->
        CardActions(
            current = current,
            pileSize = selectedKeys.size,
            enabled = actionsEnabled,
            onKeep = { current?.let(onKeepOne) },
            onClear = { current?.let(onStartSelection) },
            onSkip = { current?.let { item -> skipped = skipped + item.stableKey } },
            onClearNow = onTrash,
            modifier = modifier,
        )
    }
    val snackbarHostState = remember { SnackbarHostState() }
    KeepSnackbar(keepNotice, snackbarHostState, onUndoKeep, onDismissKeepNotice)
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            val onWater = MaterialTheme.colorScheme.onTertiary
            Column(
                modifier = Modifier.background(
                    Brush.verticalGradient(
                        listOf(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.tertiaryContainer),
                    ),
                ),
            ) {
                TopAppBar(
                    title = {
                        Text(text = title, modifier = Modifier.semantics { heading() })
                    },
                    navigationIcon = {
                        TextButton(
                            onClick = { if (cardMode) oneAtATime = false else onBack() },
                            colors = ButtonDefaults.textButtonColors(contentColor = onWater),
                        ) {
                            Text(stringResource(R.string.review_back))
                        }
                    },
                    actions = {
                        if (state is ReviewUiState.Items && !selecting) {
                            TextButton(
                                onClick = { oneAtATime = !oneAtATime },
                                colors = ButtonDefaults.textButtonColors(contentColor = onWater),
                            ) {
                                Text(
                                    stringResource(
                                        if (oneAtATime) R.string.review_show_grid else R.string.review_one_at_a_time,
                                    ),
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = onWater,
                        navigationIconContentColor = onWater,
                        actionIconContentColor = onWater,
                    ),
                )
                if (selecting) {
                    SelectionActions(
                        onSelectAll = onSelectAll,
                        onClearSelection = onClearSelection,
                        onKeep = onKeep,
                        onTrash = onTrash,
                        enabled = actionsEnabled,
                    )
                }
            }
        },
        bottomBar = {
            if (cardMode && !besideCard) cardActions(Modifier.navigationBarsPadding())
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
            is ReviewUiState.Items -> if (cardMode) {
                OneAtATime(
                    current = current,
                    position = listed.size - listed.count { it.stableKey !in selectedKeys && it.stableKey !in skipped } + 1,
                    total = listed.size,
                    pileSize = selectedKeys.size,
                    skippedCount = listed.count { it.stableKey in skipped && it.stableKey !in selectedKeys },
                    loader = thumbnails,
                    audioDetails = audioDetails,
                    playback = playback,
                    videoOutput = videoOutput,
                    onTogglePlay = onTogglePlay,
                    sideActions = if (besideCard) cardActions else null,
                    sdkInt = sdkInt,
                    enabled = actionsEnabled,
                    onSwipeKeep = { current?.let(onKeepOne) },
                    onSwipeClear = { current?.let(onStartSelection) },
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            } else LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = state.items,
                    key = { item -> item.stableKey },
                    span = { item -> GridItemSpan(if (item.mediaType == MediaType.Audio) maxLineSpan else 1) },
                ) { item ->
                    val selected = item.stableKey in selectedKeys
                    if (item.mediaType == MediaType.Audio) {
                        AudioRow(
                            item = item,
                            selected = selected,
                            selectionMode = selecting,
                            loader = audioDetails,
                            playback = playback,
                            onTogglePlay = { onTogglePlay(item.contentUri) },
                            onToggleSelection = { onToggleSelection(item) },
                            onStartSelection = { onStartSelection(item) },
                        )
                        return@items
                    }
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
                        playback = playback,
                        videoOutput = videoOutput,
                        onTogglePlay = { onTogglePlay(item.contentUri) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionActions(
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onKeep: () -> Unit,
    onTrash: () -> Unit,
    enabled: Boolean,
) {
    // Two pairs, so a large font moves Trash and Keep to a second line
    // together instead of pushing Keep off the screen.
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val onWater = MaterialTheme.colorScheme.onTertiary
        val textColors = ButtonDefaults.textButtonColors(
            contentColor = onWater,
            disabledContentColor = onWater.copy(alpha = 0.5f),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onSelectAll, colors = textColors) {
                Text(stringResource(R.string.review_select_all))
            }
            TextButton(onClick = onClearSelection, colors = textColors) {
                Text(stringResource(R.string.review_clear))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onTrash, enabled = enabled, colors = textColors) {
                Text(stringResource(R.string.review_trash))
            }
            Button(
                onClick = onKeep,
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = onWater,
                    contentColor = MaterialTheme.colorScheme.tertiaryContainer,
                ),
            ) {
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

/** Below this height (a phone in landscape) the card buttons go beside the card. */
private const val LOW_SCREEN_DP = 480
