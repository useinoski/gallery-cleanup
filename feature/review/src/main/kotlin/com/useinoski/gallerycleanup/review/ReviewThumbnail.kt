package com.useinoski.gallerycleanup.review

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.useinoski.gallerycleanup.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Loads one thumbnail. A `fun interface` is a one-method type, the same job
 * as a Java SAM interface: a test can pass a lambda instead of a class.
 *
 * The production implementation reads MediaStore through [ContentResolver].
 * It does not download anything.
 */
internal fun interface ThumbnailLoader {
    suspend fun load(contentUri: String, sizePx: Int): Bitmap?
}

internal class ContentResolverThumbnailLoader(
    private val resolver: ContentResolver,
) : ThumbnailLoader {
    override suspend fun load(contentUri: String, sizePx: Int): Bitmap? {
        val uri = Uri.parse(contentUri)
        val edge = sizePx.coerceAtLeast(1)
        return withContext(Dispatchers.IO) {
            try {
                // API 29. minSdk is 30, so this is the supported thumbnail
                // call. It reads the local MediaStore row for [uri].
                resolver.loadThumbnail(uri, Size(edge, edge), null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }
}

/**
 * The photo itself, scaled so its longest side is at most `sizePx`. The
 * system's thumbnails are only about half as wide as the screen, too small to
 * zoom into.
 */
internal class ContentResolverPhotoLoader(
    private val resolver: ContentResolver,
) : ThumbnailLoader {
    override suspend fun load(contentUri: String, sizePx: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val source = ImageDecoder.createSource(resolver, Uri.parse(contentUri))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val scale = sizePx.toFloat() / maxOf(info.size.width, info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
                // A photo cut off halfway still shows the half that is there.
                decoder.setOnPartialImageListener { true }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * How a cell is drawn. Tests read this from semantics; the cell's `when`
 * is the only thing that sets it, and the only thing that picks the bitmap.
 */
internal enum class ThumbnailPrivacy {
    /** The thumbnail, sharp. Non-sensitive items, and a sensitive item the user tapped. */
    Clear,

    /** [Modifier.blur]. API 31 and newer. */
    Blurred,

    /** A heavily downscaled bitmap. [Modifier.blur] does nothing useful on API 30. */
    Obscured,

    /** No pixels yet, or the load failed. An opaque box and a hidden icon. Never the photo. */
    Hidden,
}

internal val ThumbnailPrivacyKey = SemanticsPropertyKey<ThumbnailPrivacy>("ThumbnailPrivacy")

internal var SemanticsPropertyReceiver.thumbnailPrivacy by ThumbnailPrivacyKey

/**
 * How one cell is drawn. [sensitive] is [ReviewCategory.sensitive].
 *
 * A plain cell and a selected cell use this same function. Selection does
 * not clear the blur: [selected] wins over [revealed], so a thumbnail the
 * user had tapped open is hidden again while it is selected.
 */
internal fun thumbnailPrivacy(
    sensitive: Boolean,
    revealed: Boolean,
    hasBitmap: Boolean,
    sdkInt: Int,
    selected: Boolean = false,
): ThumbnailPrivacy = when {
    !sensitive || (revealed && !selected) -> ThumbnailPrivacy.Clear
    !hasBitmap -> ThumbnailPrivacy.Hidden
    sdkInt >= Build.VERSION_CODES.S -> ThumbnailPrivacy.Blurred
    else -> ThumbnailPrivacy.Obscured
}

/**
 * Makes [source] unrecognizable on API 30, where [Modifier.blur] is a no-op.
 *
 * The bitmap is split into [cells] by [cells]. Each block is painted with
 * the average color of the pixels it covers, which is a heavy downscale:
 * edges and faces do not survive. A hardware bitmap cannot be read; it is
 * copied first. [source] is not recycled. The caller may still be drawing it.
 */
internal fun pixelate(source: Bitmap, cells: Int = PIXEL_CELLS): Bitmap {
    val edge = cells.coerceAtLeast(1)
    val software = when (source.config) {
        Bitmap.Config.HARDWARE, null -> source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        else -> source
    }
    try {
        return blockAverage(software, edge)
    } finally {
        if (software !== source && !software.isRecycled) software.recycle()
    }
}

private fun blockAverage(source: Bitmap, edge: Int): Bitmap {
    val width = source.width.coerceAtLeast(1)
    val height = source.height.coerceAtLeast(1)
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val outW = width.coerceAtLeast(edge)
    val outH = height.coerceAtLeast(edge)
    val out = IntArray(outW * outH)
    for (cy in 0 until edge) {
        val y0 = cy * height / edge
        val y1 = ((cy + 1) * height / edge).coerceAtLeast(y0 + 1).coerceAtMost(height)
        val oy0 = cy * outH / edge
        val oy1 = ((cy + 1) * outH / edge).coerceAtLeast(oy0 + 1).coerceAtMost(outH)
        for (cx in 0 until edge) {
            val x0 = cx * width / edge
            val x1 = ((cx + 1) * width / edge).coerceAtLeast(x0 + 1).coerceAtMost(width)
            var a = 0L
            var r = 0L
            var g = 0L
            var b = 0L
            var count = 0L
            for (y in y0 until y1) {
                val row = y * width
                for (x in x0 until x1) {
                    val color = pixels[row + x]
                    a += (color ushr 24) and 0xFF
                    r += (color ushr 16) and 0xFF
                    g += (color ushr 8) and 0xFF
                    b += color and 0xFF
                    count += 1
                }
            }
            val averaged = (
                (a / count) shl 24 or
                    ((r / count) shl 16) or
                    ((g / count) shl 8) or
                    (b / count)
                ).toInt()
            val ox0 = cx * outW / edge
            val ox1 = ((cx + 1) * outW / edge).coerceAtLeast(ox0 + 1).coerceAtMost(outW)
            for (y in oy0 until oy1) {
                val row = y * outW
                for (x in ox0 until ox1) {
                    out[row + x] = averaged
                }
            }
        }
    }
    val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    result.setPixels(out, 0, outW, 0, 0, outW, outH)
    return result
}

private const val PIXEL_CELLS = 8

@Composable
internal fun ReviewThumbnail(
    item: ReviewItem,
    revealed: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    loader: ThumbnailLoader,
    sdkInt: Int,
    onReveal: () -> Unit,
    onOpen: () -> Unit,
    onToggleSelection: () -> Unit,
    onStartSelection: () -> Unit,
    modifier: Modifier = Modifier,
    playback: AudioPlayback = AudioPlayback(),
    videoOutput: VideoOutput = NoVideoOutput,
    onTogglePlay: () -> Unit = {},
) {
    var bitmap by remember(item.contentUri) { mutableStateOf<Bitmap?>(null) }
    // Null while the load is in flight. A failed load stays null, and that is
    // when a non-sensitive cell shows the broken-image icon. Sensitive cells
    // never use that icon: they stay on the hidden placeholder.
    var loadFinished by remember(item.contentUri) { mutableStateOf(false) }
    val sizePx = 256
    LaunchedEffect(item.contentUri) {
        loadFinished = false
        bitmap = null
        bitmap = loader.load(item.contentUri, sizePx)
        loadFinished = true
    }
    val privacy = thumbnailPrivacy(
        sensitive = item.sensitive,
        revealed = revealed,
        hasBitmap = bitmap != null,
        sdkInt = sdkInt,
        selected = selected,
    )
    val unavailable = privacy == ThumbnailPrivacy.Clear && loadFinished && bitmap == null
    val description = when {
        unavailable -> stringResource(R.string.review_photo_unavailable)
        privacy != ThumbnailPrivacy.Clear -> stringResource(R.string.review_hidden_photo)
        item.mediaType == MediaType.Video -> stringResource(R.string.review_video)
        else -> stringResource(R.string.review_photo)
    }
    val hidden = item.sensitive && !revealed
    val clickLabel = when {
        selectionMode -> stringResource(
            if (selected) R.string.review_deselect else R.string.review_select,
        )
        hidden -> stringResource(R.string.review_show)
        else -> stringResource(R.string.review_open)
    }
    // Long-press enters selection. Tap toggles only after that. Otherwise a
    // tap opens the full view; a blurred cell is shown first and opens on the
    // next tap. combinedClickable is
    // one modifier for both gestures; a Java view would set OnClick and
    // OnLongClick on the same widget.
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .then(
                if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag(item.testTag)
            .semantics {
                thumbnailPrivacy = privacy
                if (selectionMode) {
                    this.selected = selected
                }
                // The broken-image icon carries its own description. Setting it
                // here as well would announce the cell twice.
                if (!unavailable) {
                    contentDescription = description
                }
            }
            .combinedClickable(
                onClickLabel = clickLabel,
                onLongClickLabel = stringResource(R.string.review_select),
                onClick = {
                    if (selectionMode) onToggleSelection() else if (hidden) onReveal() else onOpen()
                },
                onLongClick = onStartSelection,
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (privacy) {
            ThumbnailPrivacy.Clear -> {
                val sharp = bitmap
                if (sharp != null) {
                    ThumbnailImage(sharp, Modifier.fillMaxSize())
                } else if (loadFinished) {
                    Icon(
                        painter = painterResource(R.drawable.ic_review_broken),
                        contentDescription = stringResource(R.string.review_photo_unavailable),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            ThumbnailPrivacy.Blurred -> bitmap?.let { sharp ->
                ThumbnailImage(sharp, Modifier.fillMaxSize().privacyBlur())
            }
            ThumbnailPrivacy.Obscured -> bitmap?.let { sharp ->
                val blocked = remember(sharp) { pixelate(sharp) }
                ThumbnailImage(blocked, Modifier.fillMaxSize())
            }
            ThumbnailPrivacy.Hidden -> Icon(
                painter = painterResource(R.drawable.ic_review_hidden),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp),
            )
        }
        if (item.playsVideo) {
            VideoPlayback(item, playback, videoOutput, buttonSize = 40.dp, Alignment.BottomStart, onTogglePlay)
        } else if (item.mediaType == MediaType.Video) {
            VideoMark(Modifier.align(Alignment.BottomStart).padding(6.dp))
        }
        // Drawn after the bitmap, so a blurred photo stays blurred and the
        // check stays sharp on top of it.
        if (selected) {
            SelectedCheck(item, Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
    }
}

/** Says that a cell is a video. Not a button: the full view plays it. */
@Composable
private fun VideoMark(modifier: Modifier) {
    Box(
        modifier = modifier.size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_review_play),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** The check on a selected cell or audio row. */
@Composable
internal fun SelectedCheck(item: ReviewItem, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .testTag(item.checkTag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_review_check),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun ThumbnailImage(bitmap: Bitmap, modifier: Modifier) {
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

/**
 * [Modifier.blur] is a no-op below API 31, and calling the platform blur
 * from an older SDK is a lint error. The cell only uses this modifier from
 * the API 31 branch; the check keeps that call legal if the branch is wrong.
 */
internal fun Modifier.privacyBlur(): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    return blur(radius = 28.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
}
