package com.useinoski.gallerycleanup.permission

import android.app.Activity
import com.useinoski.gallerycleanup.media.MediaPermissions
import com.useinoski.gallerycleanup.model.PermissionState
import com.useinoski.gallerycleanup.prefs.DeniedPermissionStore
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DevicePermissionReaderTest {
    private val audio = MediaPermissions.READ_MEDIA_AUDIO
    private val application = RuntimeEnvironment.getApplication()
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val store = object : DeniedPermissionStore {
        var stored = emptySet<String>()
        override fun deniedPermissions(): Set<String> = stored
        override fun setDeniedPermissions(permissions: Set<String>) {
            stored = permissions
        }
    }
    private var now = 1_000L
    private val reader = newReader()

    @Test
    fun closingTheQuestionWithBackKeepsItAskable() {
        // Any number of times. Android 16 answers with nothing, Android 17 with every permission.
        for (answer in listOf(emptySet(), setOf(audio), emptySet(), setOf(audio))) {
            ask(tookMillis = 1_500, answer = answer)
            assertEquals("answer $answer", PermissionState.Denied, reader.snapshot().audio)
        }
    }

    @Test
    fun denyingTwiceIsBlockedAlsoAfterARestart() {
        ask(tookMillis = 1_500, rationaleAfter = true)
        assertEquals(PermissionState.Denied, reader.snapshot().audio)
        ask(tookMillis = 1_500, rationaleAfter = false)
        assertEquals(PermissionState.PermanentlyDenied, reader.snapshot().audio)
        assertEquals(PermissionState.PermanentlyDenied, newReader().snapshot().audio)
    }

    @Test
    fun aRequestTheSystemRefusesWithoutADialogIsBlocked() {
        ask(tookMillis = 60)
        assertEquals(PermissionState.PermanentlyDenied, reader.snapshot().audio)
    }

    @Test
    fun allowingItInSettingsAndTakingItBackCanBeAskedAgain() {
        ask(tookMillis = 60)
        reader.snapshot()
        shadowOf(application).grantPermissions(audio)
        assertEquals(PermissionState.Full, reader.snapshot().audio)
        shadowOf(application).denyPermissions(audio)
        assertEquals(PermissionState.Denied, reader.snapshot().audio)
    }

    @Test
    fun aResultForARequestThisReaderDidNotStartIsNotTimed() {
        // The activity was recreated while the dialog was open.
        newReader().onResult(setOf(audio))
        assertEquals(PermissionState.Denied, reader.snapshot().audio)
    }

    private fun newReader() = DevicePermissionReader(activity, store, elapsedMillis = { now })

    private fun ask(tookMillis: Long, answer: Set<String> = setOf(audio), rationaleAfter: Boolean = false) {
        reader.onRequest()
        now += tookMillis
        shadowOf(application.packageManager).setShouldShowRequestPermissionRationale(audio, rationaleAfter)
        reader.onResult(answer)
    }
}
