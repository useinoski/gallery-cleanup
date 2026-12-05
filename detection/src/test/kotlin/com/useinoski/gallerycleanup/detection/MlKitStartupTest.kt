package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.mlkit.MlKitStartup
import org.junit.Assert.assertThrows
import org.junit.Test

class MlKitStartupTest {
    @Test
    fun alreadyInitializedCountsAsStarted() {
        MlKitStartup.startOnce { throw IllegalStateException("MlKitContext is already initialized") }
    }

    @Test
    fun otherFailuresStillSurface() {
        assertThrows(IllegalStateException::class.java) {
            MlKitStartup.startOnce { throw IllegalStateException("something else") }
        }
    }
}
