package com.useinoski.gallerycleanup.review

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

/**
 * Content URIs: the file that is playing, and the file that last failed to
 * play. [videoAspect] is width divided by height of the video that is
 * playing, null for sound and until it is known.
 */
internal data class AudioPlayback(
    val playing: String? = null,
    val failed: String? = null,
    val videoAspect: Float? = null,
)

/**
 * Plays one audio file or video at a time, so the user can hear a voice note
 * before deciding. Main thread only. A video draws on the surface given to
 * [attach]; without one only its sound plays.
 *
 * It stops at the end of the file, when another app takes the sound (a call),
 * and when headphones are unplugged: a private voice note must not carry on
 * through the loudspeaker. The review screen calls [stop] when the file is no
 * longer on screen.
 */
internal class AudioPlayer(private val context: Context) : VideoOutput {
    /** Compose state: reading it in a composable follows the changes. */
    var playback by mutableStateOf(AudioPlayback())
        private set

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop()
        }
        .build()
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stop()
    }
    private var player: MediaPlayer? = null
    private var surface: Surface? = null

    /** Play [contentUri], or stop it when it is the one playing. */
    fun toggle(contentUri: String) {
        val stopOnly = playback.playing == contentUri
        stop()
        if (!stopOnly) start(contentUri)
    }

    override fun attach(surface: Surface) {
        val current = player ?: return
        this.surface = surface
        current.setSurface(surface)
    }

    override fun detach(surface: Surface) {
        if (this.surface !== surface) return
        this.surface = null
        player?.setSurface(null)
    }

    fun stop() {
        playback = AudioPlayback()
        val current = player ?: return
        player = null
        surface = null
        current.release()
        context.unregisterReceiver(unplugged)
        audioManager.abandonAudioFocusRequest(focus)
    }

    private fun start(contentUri: String) {
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            playback = AudioPlayback(failed = contentUri)
            return
        }
        val next = MediaPlayer()
        player = next
        ContextCompat.registerReceiver(
            context,
            unplugged,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        playback = AudioPlayback(playing = contentUri)
        // A callback already queued when the player was replaced is ignored.
        next.setOnPreparedListener { if (player === next) next.start() }
        next.setOnVideoSizeChangedListener { _, width, height ->
            if (player === next && width > 0 && height > 0) {
                playback = playback.copy(videoAspect = width.toFloat() / height)
            }
        }
        next.setOnCompletionListener { if (player === next) stop() }
        next.setOnErrorListener { _, _, _ ->
            if (player === next) fail(contentUri)
            true
        }
        try {
            next.setAudioAttributes(attributes)
            next.setDataSource(context, Uri.parse(contentUri))
            next.prepareAsync()
        } catch (_: Exception) {
            // The file is gone, or access was revoked.
            fail(contentUri)
        }
    }

    private fun fail(contentUri: String) {
        stop()
        playback = AudioPlayback(failed = contentUri)
    }
}
