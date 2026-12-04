package com.useinoski.gallerycleanup.detection.mlkit

import android.content.Context
import com.google.mlkit.common.MlKit

/**
 * Starts ML Kit once per process.
 *
 * The app removes ML Kit's own startup provider, so a detector has to call
 * [MlKit.initialize]. That call throws `IllegalStateException("MlKitContext
 * is already initialized")` the second time, and ML Kit's context lives for
 * the whole process. The face and label detectors both need it, and every
 * scan pass builds new detectors, so a plain call failed for every detector
 * after the first one: the label check and, on a second scan, the face
 * check never ran.
 *
 * [start] calls [MlKit.initialize] at most once per process, and treats the
 * "already initialized" error as success.
 */
internal object MlKitStartup {
    private val lock = Any()

    @Volatile
    private var started = false

    fun start(context: Context) {
        if (started) return
        synchronized(lock) {
            if (started) return
            startOnce { MlKit.initialize(context.applicationContext) }
            started = true
        }
    }

    /** The error handling, without Android types, so a JVM test can check it. */
    internal fun startOnce(initialize: () -> Unit) {
        try {
            initialize()
        } catch (already: IllegalStateException) {
            if (already.message?.contains("already initialized") != true) throw already
        }
    }
}
