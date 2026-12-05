package com.useinoski.gallerycleanup.prefs

/**
 * The privacy screen has been dismissed. This is not a permission grant.
 */
interface OnboardingStore {
    fun isComplete(): Boolean
    fun setComplete()
}

/** The user asked Tahir to count audio. Separate from the system grant. */
interface AudioScanStore {
    fun isEnabled(): Boolean
    fun setEnabled(enabled: Boolean)
}

/**
 * Whether the next scan looks inside videos. Chosen on Home before a scan,
 * and remembered. On by default. Off still walks the video list (cheap), but
 * no frame is decoded; see `FlagPolicy.VIDEO_SKIPPED`.
 */
interface VideoScanStore {
    fun isVideoScanEnabled(): Boolean
    fun setVideoScanEnabled(enabled: Boolean)
}

/** In memory, for tests and previews. */
class MemoryVideoScanStore(private var enabled: Boolean = true) : VideoScanStore {
    override fun isVideoScanEnabled(): Boolean = enabled

    override fun setVideoScanEnabled(enabled: Boolean) {
        this.enabled = enabled
    }
}

/**
 * Which anime model the stored photo rows were checked with. Null means the
 * rows predate the anime check, so every photo needs one more look.
 */
interface AnimeScanStore {
    fun scoredAnimeModel(): String?
    fun markAnimeModelScored(model: String)
}

/**
 * Which music check the stored video rows were listened to with. Null means
 * the rows predate the music check, so every video needs one more look.
 */
interface MusicScanStore {
    fun scoredMusicModel(): String?
    fun markMusicModelScored(model: String)
}

/**
 * Which system dialogs have already been shown.
 * Android uses the same "do not show rationale" signal for "never asked" and
 * "permanently denied". This flag is how those two are told apart.
 */
interface AskedPermissionStore {
    fun wasAsked(permission: String): Boolean
    fun markAsked(permissions: Collection<String>)
}
