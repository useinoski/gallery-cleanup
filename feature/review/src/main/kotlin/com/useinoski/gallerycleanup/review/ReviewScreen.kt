package com.useinoski.gallerycleanup.review

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.rememberPagerState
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
 * Rotation also drops it, which keeps a revealed photo from staying on screen,
 * and so does closing the full view.
 * Selection is the opposite: the ViewModel stores it in a [androidx.lifecycle.SavedStateHandle],
 * which is the ViewModel form of `rememberSaveable`.
 *
 * A tap opens the full view: the grid and the card make way for one photo
 * over the whole screen ([FullView]). It takes their place in this window and
 * is not a dialog, so FLAG_SECURE covers it.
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
    photos: ThumbnailLoader = thumbnails,
    visit: Visit = Visit(),
    next: ReviewCategory? = null,
    onOpenNext: () -> Unit = {},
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
    val name = stringResource(category.titleRes)
    val listed = (state as? ReviewUiState.Items)?.items.orEmpty()
    // The photo the full view was opened on. Saved, so rotation stays there.
    var openedKey by rememberSaveable(category.key) { mutableStateOf<String?>(null) }
    // Items picked to clear leave the full view, like kept ones.
    val viewable = listed.filter { item -> item.mediaType != MediaType.Audio && item.stableKey !in selectedKeys }
    val viewing = openedKey != null && viewable.isNotEmpty()
    val closeFullView = {
        openedKey = null
        revealed = emptySet()
    }
    // The last photo was decided on. Not while loading: the list is on its way.
    LaunchedEffect(viewing, state) {
        if (openedKey != null && !viewing && state != ReviewUiState.Loading) closeFullView()
    }
    val pager = if (viewing) {
        val opened = viewable.indexOfFirst { item -> item.stableKey == openedKey }
        rememberPagerState(initialPage = opened.coerceAtLeast(0)) { viewable.size }
    } else {
        null
    }
    val page = pager?.currentPage?.coerceIn(viewable.indices) ?: 0
    val selecting = selectedKeys.isNotEmpty() && !oneAtATime && !viewing
    val cardMode = oneAtATime && state is ReviewUiState.Items && !viewing
    // Only while a card is up. With nothing left there is no grid to return
    // to, so Back leaves the screen.
    BackHandler(enabled = cardMode) { oneAtATime = false }
    BackHandler(enabled = viewing, onBack = closeFullView)
    // The one item the buttons act on. Null in the grid.
    val current = when {
        viewing -> viewable[page]
        cardMode -> nextCard(listed, selectedKeys, skipped)
        else -> null
    }
    // Hoisted, so closing the full view returns to the same place in the grid.
    val gridState = rememberLazyGridState()
    // Only a file on screen may play: the current photo, or any row of the
    // grid. Skip, Keep, Clear, a swipe, and leaving the view all end here.
    val playable = when {
        viewing -> listOfNotNull(current?.takeIf { item -> !item.sensitive || item.stableKey in revealed })
        cardMode -> listOfNotNull(current)
        else -> listed
    }
    val playingGone = playback.playing != null && playable.none { item -> item.contentUri == playback.playing }
    LaunchedEffect(playingGone) { if (playingGone) onStopPlay() }
    val title = if (viewing) {
        stringResource(R.string.review_card_position, page + 1, viewable.size)
    } else if (cardMode) {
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
            onSkip = if (viewing) null else ({ current?.let { item -> skipped = skipped + item.stableKey } }),
            onClearNow = onTrash,
            modifier = modifier,
            keepLabel = category.keepLabel,
        )
    }
    val buttonsBelow = (cardMode || viewing) && !besideCard
    // The snackbar stays until it is swiped away. So it takes its own room
    // here and does not lie on the photo the user is deciding on, or on the
    // button to the next list.
    val snackbarInBar = buttonsBelow || state == ReviewUiState.Empty
    val snackbarHostState = remember { SnackbarHostState() }
    KeepSnackbar(keepNotice, snackbarHostState, onUndoKeep, onDismissKeepNotice)
    Scaffold(
        snackbarHost = { if (!snackbarInBar) SnackbarHost(snackbarHostState) },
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
                            onClick = {
                                if (viewing) closeFullView() else if (cardMode) oneAtATime = false else onBack()
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = onWater),
                        ) {
                            Text(stringResource(R.string.review_back))
                        }
                    },
                    actions = {
                        if (state is ReviewUiState.Items && !selecting && !viewing && !category.kept) {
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
                        keepLabel = category.keepLabel,
                    )
                }
            }
        },
        bottomBar = {
            if (snackbarInBar) {
                Column(Modifier.navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                    SnackbarHost(snackbarHostState)
                    if (buttonsBelow) cardActions(Modifier)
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
            ReviewUiState.Empty -> ListEnd(
                category = category,
                visit = visit,
                next = next,
                onOpenNext = onOpenNext,
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            )
            is ReviewUiState.Items -> if (pager != null) {
                FullView(
                    items = viewable,
                    pager = pager,
                    revealed = revealed,
                    onToggleReveal = { item ->
                        val key = item.stableKey
                        revealed = if (key in revealed) revealed - key else revealed + key
                    },
                    thumbnails = thumbnails,
                    photos = photos,
                    playback = playback,
                    videoOutput = videoOutput,
                    onTogglePlay = onTogglePlay,
                    sdkInt = sdkInt,
                    modifier = Modifier.fillMaxSize().padding(padding),
                    sideActions = if (besideCard) cardActions else null,
                )
            } else if (cardMode) {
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
                    onOpen = {
                        current?.let { item ->
                            // The card was shown first, so it opens shown.
                            revealed = setOf(item.stableKey)
                            openedKey = item.stableKey
                        }
                    },
                    nextList = { NextListButton(next, onOpenNext) },
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            } else LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                state = gridState,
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
                        onReveal = { revealed = revealed + item.stableKey },
                        onOpen = { openedKey = item.stableKey },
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
    keepLabel: Int,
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
                Text(stringResource(keepLabel))
            }
        }
    }
}

/**
 * Shows "N kept" (or "N put back") until the user taps Undo or swipes the bar away.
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
        is ReviewNotice.PutBack -> stringResource(R.string.review_put_back_done, notice.count)
        ReviewNotice.KeepFailed -> stringResource(R.string.review_keep_failed)
        ReviewNotice.PutBackFailed -> stringResource(R.string.review_put_back_failed)
        ReviewNotice.UndoFailed -> stringResource(R.string.review_undo_failed)
        ReviewNotice.TrashFailed -> stringResource(R.string.review_trash_failed)
        null -> null
    }
    val undo = stringResource(R.string.review_undo)
    val offerUndo = notice is ReviewNotice.Kept || notice is ReviewNotice.PutBack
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
