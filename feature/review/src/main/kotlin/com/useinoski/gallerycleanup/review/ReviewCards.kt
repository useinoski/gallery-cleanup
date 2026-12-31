package com.useinoski.gallerycleanup.review

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.useinoski.gallerycleanup.model.MediaType
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The next item to decide on in one-at-a-time mode: the first in list order
 * that is neither in the pile to clear ([pile], the selection) nor skipped.
 * Kept items leave [items] on the next database emission, so they need no
 * set of their own. When every item is decided, this is null.
 */
internal fun nextCard(items: List<ReviewItem>, pile: Set<String>, skipped: Set<String>): ReviewItem? =
    items.firstOrNull { item -> item.stableKey !in pile && item.stableKey !in skipped }

internal const val CARD_TAG = "review-card"

/**
 * One photo, large. Drag it right to keep, left to put it on the pile to
 * clear. A short drag springs back, and so does a decision that was not
 * saved or a swipe while [enabled] is false. The whole photo is shown, never
 * cut off, and a tap opens the full view ([onOpen]). A sensitive photo stays
 * blurred until it is tapped, the same rule as a grid cell, and is blurred
 * again on the next card.
 *
 * [sideActions] puts the buttons beside the card, for a phone in landscape.
 * Null means the caller shows them in the bottom bar.
 */
@Composable
internal fun OneAtATime(
    current: ReviewItem?,
    position: Int,
    total: Int,
    pileSize: Int,
    skippedCount: Int,
    loader: ThumbnailLoader,
    audioDetails: AudioDetailsLoader,
    playback: AudioPlayback,
    videoOutput: VideoOutput,
    onTogglePlay: (String) -> Unit,
    sdkInt: Int,
    enabled: Boolean,
    onSwipeKeep: () -> Unit,
    onSwipeClear: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    sideActions: (@Composable (Modifier) -> Unit)? = null,
    nextList: @Composable () -> Unit = {},
) {
    val card: @Composable (Modifier) -> Unit = { cardModifier ->
        if (current == null) {
            DoneMessage(pileSize, skippedCount, nextList, cardModifier)
        } else {
            SwipeCard(
                item = current,
                loader = loader,
                audioDetails = audioDetails,
                playback = playback,
                videoOutput = videoOutput,
                onTogglePlay = onTogglePlay,
                sdkInt = sdkInt,
                enabled = enabled,
                onSwipeKeep = onSwipeKeep,
                onSwipeClear = onSwipeClear,
                onOpen = onOpen,
                modifier = cardModifier,
            )
        }
    }
    if (sideActions != null) {
        Row(
            modifier = modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            card(Modifier.weight(1f).fillMaxHeight())
            Column(
                modifier = Modifier.width(SIDE_WIDTH.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (current != null) CardPosition(position, total)
                sideActions(Modifier)
                if (current != null) CardHint()
            }
        }
        return
    }
    Column(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (current != null) {
            CardPosition(position, total)
            Spacer(Modifier.height(12.dp))
        }
        card(Modifier.fillMaxWidth().weight(1f))
        if (current != null) {
            CardHint(Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun CardPosition(position: Int, total: Int) {
    Text(
        text = stringResource(R.string.review_card_position, position.coerceIn(1, total), total),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CardHint(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.review_card_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

@Composable
private fun DoneMessage(
    pileSize: Int,
    skippedCount: Int,
    nextList: @Composable () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            // A skipped item is not decided. It is still in the list.
            text = if (skippedCount > 0) {
                pluralStringResource(R.plurals.review_card_done_skipped, skippedCount, skippedCount)
            } else {
                stringResource(R.string.review_card_done)
            },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        if (skippedCount > 0) {
            Text(
                text = stringResource(R.string.review_card_done_skipped_help),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (pileSize > 0) {
            Text(
                text = stringResource(R.string.review_card_done_pile),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        } else {
            nextList()
        }
    }
}

@Composable
private fun SwipeCard(
    item: ReviewItem,
    loader: ThumbnailLoader,
    audioDetails: AudioDetailsLoader,
    playback: AudioPlayback,
    videoOutput: VideoOutput,
    onTogglePlay: (String) -> Unit,
    sdkInt: Int,
    enabled: Boolean,
    onSwipeKeep: () -> Unit,
    onSwipeClear: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keyed by item: a new card starts centred, loaded fresh, and hidden again.
    val offset = remember(item.stableKey) { Animatable(0f) }
    var revealed by remember(item.stableKey) { mutableStateOf(false) }
    var bitmap by remember(item.stableKey) { mutableStateOf<Bitmap?>(null) }
    var loadFinished by remember(item.stableKey) { mutableStateOf(false) }
    LaunchedEffect(item.stableKey) {
        bitmap = loader.load(item.contentUri, CARD_SIZE_PX)
        loadFinished = true
    }
    val audio = if (item.mediaType == MediaType.Audio) rememberAudioDetails(item.contentUri, audioDetails) else null
    val scope = rememberCoroutineScope()
    // pointerInput keeps the lambda from its first composition, so the
    // current value has to be read through a state.
    val swipeEnabled by rememberUpdatedState(enabled)
    var springBack by remember(item.stableKey) { mutableStateOf<Job?>(null) }
    val threshold = with(LocalDensity.current) { SWIPE_THRESHOLD.dp.toPx() }
    val privacy = thumbnailPrivacy(
        sensitive = item.sensitive,
        revealed = revealed,
        hasBitmap = bitmap != null,
        sdkInt = sdkInt,
    )
    val description = when {
        item.mediaType == MediaType.Audio -> audio?.name ?: stringResource(R.string.review_card_audio)
        privacy != ThumbnailPrivacy.Clear -> stringResource(R.string.review_hidden_photo)
        loadFinished && bitmap == null -> stringResource(R.string.review_photo_unavailable)
        item.mediaType == MediaType.Video -> stringResource(R.string.review_video)
        else -> stringResource(R.string.review_photo)
    }
    val hidden = item.sensitive && !revealed
    Box(
        modifier = modifier
            .graphicsLayer {
                translationX = offset.value
                rotationZ = offset.value / CARD_TILT
            }
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag(CARD_TAG)
            .semantics {
                thumbnailPrivacy = privacy
                contentDescription = description
            }
            .then(
                if (item.mediaType == MediaType.Audio) {
                    Modifier
                } else {
                    Modifier.clickable(
                        onClickLabel = stringResource(if (hidden) R.string.review_show else R.string.review_open),
                    ) { if (hidden) revealed = true else onOpen() }
                },
            )
            .pointerInput(item.stableKey) {
                detectHorizontalDragGestures(
                    onDragStart = { springBack?.cancel() },
                    onDragEnd = {
                        val end = offset.value
                        val decided = swipeEnabled && abs(end) > threshold
                        if (decided) {
                            if (end > 0) onSwipeKeep() else onSwipeClear()
                        }
                        // A decided card is normally replaced by the next one
                        // before the wait is over. If it is still here, the
                        // decision was not saved, so the card comes back.
                        springBack = scope.launch {
                            if (decided) delay(SPRING_BACK_DELAY_MILLIS)
                            offset.animateTo(0f)
                        }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        scope.launch { offset.snapTo(offset.value + amount) }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val sharp = bitmap
        when {
            item.mediaType == MediaType.Audio -> AudioCard(
                details = audio,
                art = sharp,
                playing = playback.playing == item.contentUri,
                failed = playback.failed == item.contentUri,
                onTogglePlay = { onTogglePlay(item.contentUri) },
            )
            sharp != null && privacy == ThumbnailPrivacy.Clear -> CardImage(sharp, Modifier.fillMaxSize())
            sharp != null && privacy == ThumbnailPrivacy.Blurred -> CardImage(sharp, Modifier.fillMaxSize().privacyBlur())
            sharp != null && privacy == ThumbnailPrivacy.Obscured -> {
                val blocked = remember(sharp) { pixelate(sharp) }
                CardImage(blocked, Modifier.fillMaxSize())
            }
            loadFinished -> Icon(
                painter = painterResource(
                    if (hidden) R.drawable.ic_review_hidden else R.drawable.ic_review_broken,
                ),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
        }
        // Never over a blurred picture: the video would show what the blur hides.
        if (item.mediaType == MediaType.Video && privacy == ThumbnailPrivacy.Clear) {
            VideoPlayback(item, playback, videoOutput, buttonSize = 64.dp, Alignment.BottomCenter) {
                onTogglePlay(item.contentUri)
            }
        }
        if (hidden && item.mediaType != MediaType.Audio && sharp != null) TapToSee()
    }
}

/** On a blurred photo. A tap anywhere on the photo shows it. */
@Composable
internal fun TapToSee() {
    Text(
        text = stringResource(R.string.review_card_tap_to_see),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onTertiary,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun CardImage(bitmap: Bitmap, modifier: Modifier) {
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

/** An audio file's card: its name and details, under the album art if it has any. */
@Composable
private fun AudioCard(
    details: AudioDetails?,
    art: Bitmap?,
    playing: Boolean,
    failed: Boolean,
    onTogglePlay: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (art != null) {
            CardImage(
                art,
                Modifier.weight(1f, fill = false).sizeIn(maxWidth = 200.dp, maxHeight = 200.dp),
            )
        }
        Text(
            text = details?.name ?: stringResource(R.string.review_card_audio),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        AudioSummary(details, failed)
        PlayButton(playing, onTogglePlay, Modifier.padding(top = 8.dp).size(64.dp))
    }
}

/**
 * The buttons of one-at-a-time mode and the full view: Clear and Keep for the
 * photo on screen, Skip (null in the full view, where a swipe does that), and
 * once something is on the pile, one button that sends the whole pile to the
 * system trash (the system asks before anything moves).
 */
@Composable
internal fun CardActions(
    current: ReviewItem?,
    pileSize: Int,
    enabled: Boolean,
    onKeep: () -> Unit,
    onClear: () -> Unit,
    onSkip: (() -> Unit)?,
    onClearNow: () -> Unit,
    modifier: Modifier = Modifier,
    keepLabel: Int = R.string.review_card_keep,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        if (current != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    onClick = onClear,
                    enabled = enabled,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(52.dp),
                ) {
                    Text(stringResource(R.string.review_card_clear))
                }
                Button(
                    onClick = onKeep,
                    enabled = enabled,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(52.dp),
                ) {
                    Text(stringResource(keepLabel))
                }
            }
            if (onSkip != null) {
                TextButton(onClick = onSkip, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.review_card_skip))
                }
            } else if (pileSize > 0) {
                Spacer(Modifier.height(10.dp))
            }
        }
        if (pileSize > 0) {
            Button(
                onClick = onClearNow,
                enabled = enabled,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                ),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(stringResource(R.string.review_card_pile, pileSize))
            }
        }
    }
}

internal const val CARD_SIZE_PX = 1080
private const val SWIPE_THRESHOLD = 120
private const val SPRING_BACK_DELAY_MILLIS = 400L
private const val CARD_TILT = 40f
internal const val SIDE_WIDTH = 280
