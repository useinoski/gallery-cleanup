package com.useinoski.gallerycleanup.prefs

import android.content.SharedPreferences
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.scan.AnimeRescan
import com.useinoski.gallerycleanup.scan.VideoMusicRescan
import com.useinoski.gallerycleanup.settings.NudityStrictness
import com.useinoski.gallerycleanup.settings.ReviewSettingsStore
import com.useinoski.gallerycleanup.settings.optInCategories

internal const val GALLERY_PREFS = "gallery_cleanup"

/**
 * On-device flags. None of these is a cached permission grant. The grant is
 * re-read from the system every time the screen resumes, because Android can
 * revoke it while the process is still alive.
 *
 * `commit()` is used instead of `apply()` so the following line can read the
 * new value. These writes are a few booleans; blocking the main thread for
 * that is cheaper than racing the read.
 */
class GalleryPreferences(
    private val prefs: SharedPreferences,
) : OnboardingStore, AudioScanStore, VideoScanStore, AskedPermissionStore, ReviewSettingsStore,
    AnimeScanStore, FullRescanStore, MusicScanStore {

    override fun isComplete(): Boolean = prefs.getBoolean(KEY_ONBOARDING, false)

    /**
     * Also records the current anime model as scored. Onboarding comes
     * before the first scan, so a fresh install has no rows that predate the
     * anime check, and its first scan should not classify every photo twice.
     * The music check is recorded the same way, so no video is heard twice.
     */
    override fun setComplete() {
        prefs.edit()
            .putBoolean(KEY_ONBOARDING, true)
            .putString(KEY_ANIME_SCORED, AnimeRescan.CURRENT)
            .putString(KEY_MUSIC_SCORED, VideoMusicRescan.CURRENT)
            .commit()
    }

    override fun isEnabled(): Boolean = prefs.getBoolean(KEY_AUDIO, false)

    override fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUDIO, enabled).commit()
    }

    override fun isVideoScanEnabled(): Boolean = prefs.getBoolean(KEY_VIDEO, true)

    override fun setVideoScanEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VIDEO, enabled).commit()
    }

    override fun wasAsked(permission: String): Boolean = asked().contains(permission)

    override fun markAsked(permissions: Collection<String>) {
        if (permissions.isEmpty()) return
        // getStringSet can return the live set stored in the preferences object.
        // Mutating that set and writing it back is silently ignored. `asked()`
        // copies it, and `+` builds a new set.
        prefs.edit().putStringSet(KEY_ASKED, asked() + permissions).commit()
    }

    private fun asked(): Set<String> = prefs.getStringSet(KEY_ASKED, emptySet()).orEmpty().toSet()

    /**
     * Stored as [MediaCategory.id]. An id this build does not know is ignored.
     * The [optInCategories] are the other way round: they are hidden unless
     * their id is in the shown set, so a fresh install and an upgrade both
     * start with them off.
     */
    override fun hiddenCategories(): Set<MediaCategory> {
        val hidden = hiddenIds().mapNotNullTo(LinkedHashSet()) { id -> MediaCategory.fromId(id) }
        hidden -= optInCategories
        val shownOptIn = shownOptInIds()
        optInCategories.filterTo(hidden) { category -> category.id !in shownOptIn }
        return hidden
    }

    override fun setCategoryShown(category: MediaCategory, shown: Boolean) {
        if (category in optInCategories) {
            val ids = if (shown) shownOptInIds() + category.id else shownOptInIds() - category.id
            prefs.edit().putStringSet(KEY_SHOWN_OPT_IN, ids).commit()
            return
        }
        val ids = if (shown) hiddenIds() - category.id else hiddenIds() + category.id
        prefs.edit().putStringSet(KEY_HIDDEN_CATEGORIES, ids).commit()
    }

    private fun shownOptInIds(): Set<String> =
        prefs.getStringSet(KEY_SHOWN_OPT_IN, emptySet()).orEmpty().toSet()

    private fun hiddenIds(): Set<String> =
        prefs.getStringSet(KEY_HIDDEN_CATEGORIES, emptySet()).orEmpty().toSet()

    override fun nudityStrictness(): NudityStrictness =
        NudityStrictness.fromId(prefs.getString(KEY_NUDITY_STRICTNESS, null))

    override fun setNudityStrictness(strictness: NudityStrictness) {
        prefs.edit().putString(KEY_NUDITY_STRICTNESS, strictness.id).commit()
    }

    /**
     * Missing means the rows predate this setting, and those were scored
     * with [NudityStrictness.DEFAULT]. A fresh install has no rows, so the
     * same answer is right there too.
     */
    override fun scoredNudityStrictness(): NudityStrictness =
        NudityStrictness.fromId(prefs.getString(KEY_NUDITY_SCORED, null))

    override fun markNudityStrictnessScored(strictness: NudityStrictness) {
        prefs.edit().putString(KEY_NUDITY_SCORED, strictness.id).commit()
    }

    /**
     * Missing means the rows were scored before photo rules were versioned,
     * which is version 1. A fresh install has no rows, and its first scan
     * records the current version before it starts, so nothing is scored
     * twice. See `NudityRescore.recordCurrentLevels`.
     */
    override fun scoredPhotoRulesVersion(): Int = prefs.getInt(KEY_PHOTO_RULES_SCORED, 1)

    override fun markPhotoRulesScored(version: Int) {
        prefs.edit().putInt(KEY_PHOTO_RULES_SCORED, version).commit()
    }

    /** Missing means the rows were scored before the anime check existed. */
    override fun scoredAnimeModel(): String? = prefs.getString(KEY_ANIME_SCORED, null)

    override fun markAnimeModelScored(model: String) {
        prefs.edit().putString(KEY_ANIME_SCORED, model).commit()
    }

    /** Stored as the constant name. A name this build does not know is [FullRescanState.None]. */
    override fun fullRescanState(): FullRescanState {
        val stored = prefs.getString(KEY_FULL_RESCAN, null) ?: return FullRescanState.None
        return FullRescanState.entries.firstOrNull { state -> state.name == stored } ?: FullRescanState.None
    }

    override fun setFullRescanState(state: FullRescanState) {
        if (state == FullRescanState.None) {
            prefs.edit().remove(KEY_FULL_RESCAN).commit()
        } else {
            prefs.edit().putString(KEY_FULL_RESCAN, state.name).commit()
        }
    }

    /** Missing means the video rows were scored before the music check existed. */
    override fun scoredMusicModel(): String? = prefs.getString(KEY_MUSIC_SCORED, null)

    override fun markMusicModelScored(model: String) {
        prefs.edit().putString(KEY_MUSIC_SCORED, model).commit()
    }

    private companion object {
        const val KEY_ONBOARDING = "onboarding_complete"
        const val KEY_AUDIO = "audio_scanning_enabled"
        const val KEY_VIDEO = "video_scanning_enabled"
        const val KEY_ASKED = "asked_permissions"
        const val KEY_HIDDEN_CATEGORIES = "hidden_categories"
        const val KEY_SHOWN_OPT_IN = "shown_opt_in_categories"
        const val KEY_NUDITY_STRICTNESS = "nudity_strictness"
        const val KEY_NUDITY_SCORED = "nudity_strictness_scored"
        const val KEY_PHOTO_RULES_SCORED = "photo_rules_scored"
        const val KEY_ANIME_SCORED = "anime_model_scored"
        const val KEY_FULL_RESCAN = "full_rescan_state"
        const val KEY_MUSIC_SCORED = "music_model_scored"
    }
}
