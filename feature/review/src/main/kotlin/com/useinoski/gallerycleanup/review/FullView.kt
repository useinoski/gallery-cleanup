package com.useinoski.gallerycleanup.review

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.useinoski.gallerycleanup.model.MediaType

/** The page on screen in the full view. */
internal val ReviewItem.fullTag: String
    get() = "review-full-${mediaType.name}-$id"

/**
 * Photos and videos over the whole screen: all of the picture, zoom, and a
 * swipe for the next one. Keep and Clear take an item out of [items], which
 * brings up the one after it.
 *
 * A sensitive photo that is not in [revealed] is blurred and cannot be zoomed
 * or played; a tap shows it. [sideActions] is the buttons beside the picture,
 * for a phone in landscape.
 */
@Composable
internal fun FullView(
    items: List<ReviewItem>,
    pager: PagerState,
    revealed: Set<String>,
    onToggleReveal: (ReviewItem) -> Unit,
    thumbnails: ThumbnailLoader,
    photos: ThumbnailLoader,
    playback: AudioPlayback,
    videoOutput: VideoOutput,
    onTogglePlay: (String) -> Unit,
    sdkInt: Int,
    modifier: Modifier = Modifier,
    sideActions: (@Composable (Modifier) -> Unit)? = null,
) {
    Row(modifier) {
        HorizontalPager(
            state = pager,
            key = { page -> items.getOrNull(page)?.stableKey ?: page },
            modifier = Modifier.weight(1f).fillMaxHeight().background(Color.Black),
        ) { page ->
            // The pager can ask once more for a page that was just decided on.
            val item = items.getOrNull(page) ?: return@HorizontalPager
            FullPage(
                item = item,
                revealed = item.stableKey in revealed,
                onToggleReveal = { onToggleReveal(item) },
                thumbnails = thumbnails,
                photos = photos,
                playback = playback,
                videoOutput = videoOutput,
                onTogglePlay = { onTogglePlay(item.contentUri) },
                sdkInt = sdkInt,
            )
        }
        if (sideActions != null) {
            Column(
                modifier = Modifier.width(SIDE_WIDTH.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                sideActions(Modifier)
            }
        }
    }
}

@Composable
private fun FullPage(
    item: ReviewItem,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
    thumbnails: ThumbnailLoader,
    photos: ThumbnailLoader,
    playback: AudioPlayback,
    videoOutput: VideoOutput,
    onTogglePlay: () -> Unit,
    sdkInt: Int,
) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loadFinished by remember { mutableStateOf(false) }
    val privacy = thumbnailPrivacy(
        sensitive = item.sensitive,
        revealed = revealed,
        hasBitmap = bitmap != null,
        sdkInt = sdkInt,
    )
    val clear = privacy == ThumbnailPrivacy.Clear
    // The small picture first, so the page is never empty for long. The whole
    // photo is read only when it may be shown.
    LaunchedEffect(clear) {
        if (bitmap == null) bitmap = thumbnails.load(item.contentUri, CARD_SIZE_PX)
        if (clear && item.mediaType == MediaType.Image) {
            photos.load(item.contentUri, FULL_SIZE_PX)?.let { photo -> bitmap = photo }
        }
        loadFinished = true
    }
    val description = stringResource(
        when {
            !clear -> R.string.review_hidden_photo
            loadFinished && bitmap == null -> R.string.review_photo_unavailable
            item.mediaType == MediaType.Video -> R.string.review_video
            else -> R.string.review_photo
        },
    )
    val revealLabel = stringResource(if (revealed) R.string.review_hide else R.string.review_show)
    val currentToggle by rememberUpdatedState(onToggleReveal)
    val onTap: (() -> Unit)? = if (item.sensitive) ({ currentToggle() }) else null
    val isVideo = item.mediaType == MediaType.Video
    // A sharp photo listens for the tap itself, next to its zoom gestures.
    val zoomable = clear && !isVideo && bitmap != null
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            // Around the content and not on the picture: a playing video lies
            // over it and would keep the tap, and a file that cannot be read
            // has no picture to tap on.
            .then(
                if (!zoomable && onTap != null) {
                    Modifier.pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
                } else {
                    Modifier
                },
            )
            .testTag(item.fullTag)
            .semantics {
                thumbnailPrivacy = privacy
                contentDescription = description
                if (item.sensitive) {
                    onClick(revealLabel) {
                        currentToggle()
                        true
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val sharp = bitmap
        when {
            sharp != null && zoomable -> ZoomablePhoto(sharp, onTap)
            sharp != null && clear -> PlainPhoto(sharp, Modifier)
            sharp != null -> {
                val hidden = if (privacy == ThumbnailPrivacy.Obscured) remember(sharp) { pixelate(sharp) } else sharp
                PlainPhoto(hidden, if (privacy == ThumbnailPrivacy.Blurred) Modifier.privacyBlur() else Modifier)
            }
            loadFinished && clear -> Icon(
                painter = painterResource(R.drawable.ic_review_broken),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.size(48.dp),
            )
        }
        if (isVideo && clear) {
            VideoPlayback(item, playback, videoOutput, buttonSize = 64.dp, Alignment.BottomCenter, onTogglePlay)
        }
        if (!clear && loadFinished) TapToSee()
    }
}

@Composable
private fun PlainPhoto(bitmap: Bitmap, modifier: Modifier) {
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier.fillMaxSize(),
    )
}

/**
 * Pinch or double-tap to zoom, drag to move around. A one-finger drag on a
 * photo that is not zoomed is left to the pager, so it turns the page.
 */
@Composable
private fun ZoomablePhoto(bitmap: Bitmap, onTap: (() -> Unit)?) {
    var zoom by remember { mutableStateOf(Zoom()) }
    val photo by rememberUpdatedState(Size(bitmap.width.toFloat(), bitmap.height.toFloat()))
    val tap by rememberUpdatedState(onTap)
    val gestures = Modifier
        .pointerInput(Unit) {
            detectTapGestures(
                onDoubleTap = { at ->
                    zoom = if (zoom.scale > 1f) {
                        Zoom()
                    } else {
                        zoom.by(DOUBLE_TAP_SCALE, Offset.Zero, at - size.toSize().center, size.toSize(), photo)
                    }
                },
                onTap = { tap?.invoke() },
            )
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    val fingers = event.changes.count { change -> change.pressed }
                    if (fingers > 1 || (fingers == 1 && zoom.scale > 1f)) {
                        val view = size.toSize()
                        val at = event.calculateCentroid(useCurrent = false) - view.center
                        zoom = zoom.by(event.calculateZoom(), event.calculatePan(), at, view, photo)
                        event.changes.forEach { change -> if (change.positionChanged()) change.consume() }
                    }
                } while (event.changes.any { change -> change.pressed })
            }
        }
    PlainPhoto(
        bitmap,
        gestures.graphicsLayer {
            scaleX = zoom.scale
            scaleY = zoom.scale
            translationX = zoom.offset.x
            translationY = zoom.offset.y
        },
    )
}

/** How far a photo is zoomed in, and how far its middle is from the middle of the view, in pixels. */
internal data class Zoom(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    /**
     * Zooms by [factor] around [at] (measured from the middle of the view)
     * and moves by [pan]. The [photo] fits the [view] at scale 1. It cannot
     * be moved past its own edge, so there is no way to lose it.
     */
    fun by(factor: Float, pan: Offset, at: Offset, view: Size, photo: Size): Zoom {
        if (view.isEmpty() || photo.isEmpty()) return this
        val next = (scale * factor).coerceIn(1f, MAX_SCALE)
        val moved = (offset - at) * (next / scale) + at + pan
        val fit = minOf(view.width / photo.width, view.height / photo.height) * next
        val roomX = ((photo.width * fit - view.width) / 2).coerceAtLeast(0f)
        val roomY = ((photo.height * fit - view.height) / 2).coerceAtLeast(0f)
        return Zoom(next, Offset(moved.x.coerceIn(-roomX, roomX), moved.y.coerceIn(-roomY, roomY)))
    }
}

/** The longest side a photo is read at. Enough to zoom in, and about 36 MB at most. */
internal const val FULL_SIZE_PX = 3072
private const val MAX_SCALE = 5f
private const val DOUBLE_TAP_SCALE = 2.5f
