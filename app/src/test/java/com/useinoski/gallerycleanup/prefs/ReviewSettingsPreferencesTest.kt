package com.useinoski.gallerycleanup.prefs

import android.content.Context
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.scan.AnimeRescan
import com.useinoski.gallerycleanup.scan.VideoMusicRescan
import com.useinoski.gallerycleanup.scan.FlagPolicy
import com.useinoski.gallerycleanup.settings.NudityStrictness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReviewSettingsPreferencesTest {
    private val shared = RuntimeEnvironment.getApplication()
        .getSharedPreferences("review-settings-test", Context.MODE_PRIVATE)
        .also { prefs -> prefs.edit().clear().commit() }

    @Test
    fun aFreshInstallShowsEveryListAtBalanced() {
        val prefs = GalleryPreferences(shared)
        assertEquals(emptySet<MediaCategory>(), prefs.hiddenCategories())
        assertEquals(NudityStrictness.Balanced, prefs.nudityStrictness())
        assertEquals(NudityStrictness.Balanced, prefs.scoredNudityStrictness())
    }

    @Test
    fun onboardingMarksTheAnimeModelScoredSoAFreshInstallDoesNotRescan() {
        val upgraded = GalleryPreferences(shared)
        // An install that finished onboarding before the anime check has no value.
        assertNull(upgraded.scoredAnimeModel())

        assertNull(upgraded.scoredMusicModel())
        upgraded.setComplete()
        assertEquals(AnimeRescan.CURRENT, GalleryPreferences(shared).scoredAnimeModel())
        // A fresh install has no videos scored before the music check either.
        assertEquals(VideoMusicRescan.CURRENT, GalleryPreferences(shared).scoredMusicModel())

        upgraded.markAnimeModelScored("newer-model")
        assertEquals("newer-model", GalleryPreferences(shared).scoredAnimeModel())
    }

    @Test
    fun videoScanningIsOnByDefaultAndTheChoiceIsRemembered() {
        assertEquals(true, GalleryPreferences(shared).isVideoScanEnabled())
        GalleryPreferences(shared).setVideoScanEnabled(false)
        assertEquals(false, GalleryPreferences(shared).isVideoScanEnabled())
    }

    @Test
    fun hiddenListsAndStrictnessSurviveANewInstance() {
        val first = GalleryPreferences(shared)
        first.setCategoryShown(MediaCategory.People, shown = false)
        first.setCategoryShown(MediaCategory.Music, shown = false)
        first.setCategoryShown(MediaCategory.Music, shown = true)
        first.setNudityStrictness(NudityStrictness.Strict)
        first.markNudityStrictnessScored(NudityStrictness.Relaxed)

        val second = GalleryPreferences(shared)
        assertEquals(setOf(MediaCategory.People), second.hiddenCategories())
        assertEquals(NudityStrictness.Strict, second.nudityStrictness())
        assertEquals(NudityStrictness.Relaxed, second.scoredNudityStrictness())
    }

    @Test
    fun unknownStoredValuesFallBackInsteadOfCrashing() {
        shared.edit()
            .putStringSet("hidden_categories", setOf("people", "from-a-newer-build"))
            .putString("nudity_strictness", "extreme")
            .commit()
        val prefs = GalleryPreferences(shared)
        assertEquals(setOf(MediaCategory.People), prefs.hiddenCategories())
        assertEquals(NudityStrictness.Balanced, prefs.nudityStrictness())
    }

    @Test
    fun photoRulesStartAtVersionOneAndSurviveANewInstance() {
        assertEquals(1, GalleryPreferences(shared).scoredPhotoRulesVersion())
        GalleryPreferences(shared).markPhotoRulesScored(FlagPolicy.PHOTO_RULES_VERSION)
        assertEquals(FlagPolicy.PHOTO_RULES_VERSION, GalleryPreferences(shared).scoredPhotoRulesVersion())
    }
}
