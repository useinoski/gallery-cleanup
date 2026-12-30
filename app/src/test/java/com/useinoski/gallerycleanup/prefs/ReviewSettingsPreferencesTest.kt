package com.useinoski.gallerycleanup.prefs

import android.content.Context
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.scan.AnimeRescan
import com.useinoski.gallerycleanup.scan.VideoMusicRescan
import com.useinoski.gallerycleanup.scan.FlagPolicy
import com.useinoski.gallerycleanup.settings.NudityStrictness
import com.useinoski.gallerycleanup.settings.optInCategories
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
        // Every list but the People filter's, which waits for the user to pick it.
        assertEquals(optInCategories, prefs.hiddenCategories())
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
        assertEquals(setOf(MediaCategory.People) + optInCategories, second.hiddenCategories())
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
        assertEquals(setOf(MediaCategory.People) + optInCategories, prefs.hiddenCategories())
        assertEquals(NudityStrictness.Balanced, prefs.nudityStrictness())
    }

    @Test
    fun thePeopleFilterListsStartHiddenAndRememberTheChoice() {
        val first = GalleryPreferences(shared)
        assertEquals(optInCategories, first.hiddenCategories())

        first.setCategoryShown(MediaCategory.Women, shown = true)
        assertEquals(setOf(MediaCategory.Men), GalleryPreferences(shared).hiddenCategories())

        first.setCategoryShown(MediaCategory.Women, shown = false)
        first.setCategoryShown(MediaCategory.Men, shown = true)
        assertEquals(setOf(MediaCategory.Women), GalleryPreferences(shared).hiddenCategories())

        // An old hidden-list entry for one of them does not override the shown set.
        shared.edit().putStringSet("hidden_categories", setOf("men")).commit()
        assertEquals(setOf(MediaCategory.Women), GalleryPreferences(shared).hiddenCategories())
    }

    @Test
    fun photoRulesStartAtVersionOneAndSurviveANewInstance() {
        assertEquals(1, GalleryPreferences(shared).scoredPhotoRulesVersion())
        GalleryPreferences(shared).markPhotoRulesScored(FlagPolicy.PHOTO_RULES_VERSION)
        assertEquals(FlagPolicy.PHOTO_RULES_VERSION, GalleryPreferences(shared).scoredPhotoRulesVersion())
    }

    @Test
    fun deniedPermissionsSurviveANewInstanceAndCanBeCleared() {
        assertEquals(emptySet<String>(), GalleryPreferences(shared).deniedPermissions())
        GalleryPreferences(shared).setDeniedPermissions(setOf("a", "b"))
        assertEquals(setOf("a", "b"), GalleryPreferences(shared).deniedPermissions())
        GalleryPreferences(shared).setDeniedPermissions(emptySet())
        assertEquals(emptySet<String>(), GalleryPreferences(shared).deniedPermissions())
    }

    @Test
    fun aFullRescanRequestSurvivesARestartUntilCleared() {
        assertEquals(FullRescanState.None, GalleryPreferences(shared).fullRescanState())
        GalleryPreferences(shared).setFullRescanState(FullRescanState.Requested)
        assertEquals(FullRescanState.Requested, GalleryPreferences(shared).fullRescanState())
        GalleryPreferences(shared).setFullRescanState(FullRescanState.Walking)
        assertEquals(FullRescanState.Walking, GalleryPreferences(shared).fullRescanState())
        GalleryPreferences(shared).setFullRescanState(FullRescanState.None)
        assertEquals(FullRescanState.None, GalleryPreferences(shared).fullRescanState())

        shared.edit().putString("full_rescan_state", "SomeFutureState").commit()
        assertEquals(FullRescanState.None, GalleryPreferences(shared).fullRescanState())
    }
}
