package com.useinoski.gallerycleanup.locked

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.media.ThumbnailUtils
import android.os.CancellationSignal
import android.util.Size
import com.useinoski.gallerycleanup.model.MediaType
import java.io.File

/**
 * True when the phone has a PIN, pattern or password. Fingerprint and face
 * need one of those too, so this is the one check. Without it the locked
 * folder cannot be opened: it uses the phone's own lock, not a separate
 * app PIN that could be forgotten or guessed.
 */
internal fun isDeviceSecure(context: Context): Boolean =
    context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

/**
 * Shows the system unlock sheet: fingerprint or face where set up, with
 * PIN, pattern or password always offered. This is the framework
 * [BiometricPrompt] (API 28), not the androidx library: minSdk is 30, where
 * `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` is supported directly, so no new
 * dependency is needed. Weak biometrics are allowed because this is a
 * screen gate, like the phone's own lock screen; no key is unlocked by it.
 *
 * [onResult] runs on the main thread, once, with true on success. Returns
 * the signal that cancels the sheet.
 */
internal fun promptDeviceUnlock(
    activity: Activity,
    title: String,
    subtitle: String,
    onResult: (Boolean) -> Unit,
): CancellationSignal {
    val prompt = BiometricPrompt.Builder(activity)
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
        .build()
    val signal = CancellationSignal()
    prompt.authenticate(
        signal,
        activity.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onResult(true)
            }

            // Cancel, lockout, no screen lock. A single wrong finger is
            // onAuthenticationFailed, which keeps the sheet open, so it is
            // not handled here.
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onResult(false)
            }
        },
    )
    return signal
}

/**
 * A bitmap of a locked file no larger than about [maxEdge] pixels on its
 * long side, or null. Reads the app's own file; nothing goes through
 * MediaStore, so the system never learns about it.
 *
 * Images use [ImageDecoder], which applies the EXIF rotation. Video takes
 * a frame through [ThumbnailUtils]. Audio uses the embedded album art when
 * there is one.
 */
internal fun decodeLocked(file: File, type: MediaType, maxEdge: Int): Bitmap? {
    val edge = maxEdge.coerceAtLeast(1)
    return try {
        when (type) {
            MediaType.Image -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.setTargetSampleSize(sampleSizeFor(info.size.width, info.size.height, edge))
            }
            MediaType.Video -> ThumbnailUtils.createVideoThumbnail(file, Size(edge, edge), null)
            MediaType.Audio -> ThumbnailUtils.createAudioThumbnail(file, Size(edge, edge), null)
        }
    } catch (_: Exception) {
        null
    }
}
