package com.useinoski.gallerycleanup.media

import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionDenialsTest {
    private val audio = MediaPermissions.READ_MEDIA_AUDIO
    private val images = MediaPermissions.READ_MEDIA_IMAGES
    private val videos = MediaPermissions.READ_MEDIA_VIDEO

    @Test
    fun aQuestionClosedWithoutAnAnswerIsNotADenial() {
        // Android 16 answers with nothing, however fast the user was.
        val afterBack = PermissionDenials.afterRequest(emptySet(), emptyList(), tookMillis = 120)
        assertEquals(emptySet<String>(), reading(afterBack))
        // Android 17 lists the permissions anyway. The time tells it was a dialog.
        val afterDialog = PermissionDenials.afterRequest(emptySet(), listOf(audio), tookMillis = 900)
        assertEquals(emptySet<String>(), reading(afterDialog))
    }

    @Test
    fun aDenialIsRememberedWhenTheSystemStopsAsking() {
        // First "Don't allow": the system reports a rationale. Second: it stops.
        val once = reading(emptySet(), rationale = setOf(audio))
        assertEquals(setOf(audio), once)
        assertEquals(setOf(audio), reading(once, rationale = emptySet()))
    }

    @Test
    fun aRequestThatShowedNoDialogIsADenial() {
        assertEquals(
            setOf(audio),
            PermissionDenials.afterRequest(emptySet(), listOf(audio), tookMillis = 40),
        )
    }

    @Test
    fun aGrantForgetsTheDenial() {
        assertEquals(setOf(images), reading(setOf(audio, images), granted = setOf(audio)))
    }

    @Test
    fun selectedPhotosForgetTheDenialOfBothPhotoPermissions() {
        val granted = setOf(MediaPermissions.READ_MEDIA_VISUAL_USER_SELECTED)
        // The system can report a rationale for the full permissions at the same time.
        assertEquals(
            setOf(audio),
            reading(setOf(audio, images, videos), granted = granted, rationale = setOf(images, videos)),
        )
    }

    private fun reading(
        denied: Set<String>,
        granted: Set<String> = emptySet(),
        rationale: Set<String> = emptySet(),
    ): Set<String> = PermissionDenials.afterReading(denied, granted) { permission -> permission in rationale }
}
