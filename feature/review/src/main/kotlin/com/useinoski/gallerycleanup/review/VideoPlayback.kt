package com.useinoski.gallerycleanup.review

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** Where the player draws the picture of a video. Main thread only. */
internal interface VideoOutput {
    fun attach(surface: Surface)

    /** Stops drawing on [surface]. Does nothing when another surface has replaced it. */
    fun detach(surface: Surface)
}

/** Draws nowhere. For tests. */
internal object NoVideoOutput : VideoOutput {
    override fun attach(surface: Surface) = Unit
    override fun detach(surface: Surface) = Unit
}

internal const val VIDEO_TAG = "review-video"

/**
 * The play button of a video, drawn over its thumbnail, and the moving
 * picture while it plays. Used by the grid cell and by the large card.
 *
 * The button is at the edge, so that Stop does not cover the picture.
 */
@Composable
internal fun BoxScope.VideoPlayback(
    item: ReviewItem,
    playback: AudioPlayback,
    output: VideoOutput,
    buttonSize: Dp,
    buttonAlignment: Alignment,
    onTogglePlay: () -> Unit,
) {
    val playing = playback.playing == item.contentUri
    if (playing) {
        // Black bars around a picture of another shape. Until the shape is
        // known the thumbnail stays visible.
        val aspect = playback.videoAspect
        Box(
            modifier = Modifier.fillMaxSize().background(if (aspect != null) Color.Black else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            key(item.contentUri) {
                VideoPicture(output, if (aspect != null) Modifier.aspectRatio(aspect) else Modifier.fillMaxSize())
            }
        }
    }
    if (playback.failed == item.contentUri) {
        Text(
            text = stringResource(R.string.review_audio_failed),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
    PlayButton(playing, onTogglePlay, Modifier.align(buttonAlignment).padding(6.dp).size(buttonSize))
}

/**
 * A [TextureView] and not a `SurfaceView`: it is part of the window, so it
 * moves and tilts with the swiped card and the window's FLAG_SECURE covers it.
 */
@Composable
private fun VideoPicture(output: VideoOutput, modifier: Modifier) {
    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                // See-through until the first picture is drawn.
                isOpaque = false
                keepScreenOn = true
                surfaceTextureListener = SurfaceForwarder(output)
            }
        },
        modifier = modifier.testTag(VIDEO_TAG),
    )
}

private class SurfaceForwarder(private val output: VideoOutput) : TextureView.SurfaceTextureListener {
    private var surface: Surface? = null

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(texture).also(output::attach)
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        surface?.let { old ->
            output.detach(old)
            old.release()
        }
        surface = null
        return true
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}
