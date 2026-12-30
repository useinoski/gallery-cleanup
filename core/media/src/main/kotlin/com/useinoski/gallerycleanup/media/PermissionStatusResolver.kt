package com.useinoski.gallerycleanup.media

import com.useinoski.gallerycleanup.model.LibraryAccess
import com.useinoski.gallerycleanup.model.PermissionState

/**
 * Permission name strings. They match `android.Manifest.permission` but are
 * copied here so the resolver does not touch the Android framework. The
 * framework jar used by JVM unit tests throws if you call real Android methods;
 * these are just strings, so the tests stay plain JUnit.
 */
object MediaPermissions {
    const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    const val READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO"
    const val READ_MEDIA_AUDIO = "android.permission.READ_MEDIA_AUDIO"
    const val READ_MEDIA_VISUAL_USER_SELECTED = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"

    val all: List<String> = listOf(
        READ_EXTERNAL_STORAGE,
        READ_MEDIA_IMAGES,
        READ_MEDIA_VIDEO,
        READ_MEDIA_AUDIO,
        READ_MEDIA_VISUAL_USER_SELECTED,
    )
}

object ApiLevel {
    /** Android 13. Photos, video, and audio become separate permissions. */
    const val TIRAMISU = 33

    /** Android 14. The user can grant a selected set of photos and videos. */
    const val UPSIDE_DOWN_CAKE = 34
}

/**
 * Turns the grants the system reports into [LibraryAccess].
 *
 * The two function arguments are the Kotlin form of a Java `Predicate<String>`:
 * one method, no class of its own. Callers pass `denials::wasDenied`.
 *
 * "Never asked", "closed with Back" and "permanently denied" all make
 * `shouldShowRequestPermissionRationale` return false. Only for the last one
 * does the system refuse to show the dialog again. [wasDenied] separates it:
 * it records that the user has said no, see [PermissionDenials]. That a dialog
 * was shown is not enough, because the user may have closed it unanswered.
 * It does not record the grant. The grant is the [granted] set, re-read from
 * the system on every call.
 */
object PermissionStatusResolver {
    fun resolve(
        sdkInt: Int,
        granted: Set<String>,
        shouldShowRationale: (String) -> Boolean,
        wasDenied: (String) -> Boolean,
    ): LibraryAccess {
        if (sdkInt < ApiLevel.TIRAMISU) {
            val storage = level(
                permission = MediaPermissions.READ_EXTERNAL_STORAGE,
                granted = granted,
                shouldShowRationale = shouldShowRationale,
                wasDenied = wasDenied,
            )
            return LibraryAccess(images = storage, videos = storage, audio = storage)
        }
        return LibraryAccess(
            images = visual(
                sdkInt = sdkInt,
                fullPermission = MediaPermissions.READ_MEDIA_IMAGES,
                granted = granted,
                shouldShowRationale = shouldShowRationale,
                wasDenied = wasDenied,
            ),
            videos = visual(
                sdkInt = sdkInt,
                fullPermission = MediaPermissions.READ_MEDIA_VIDEO,
                granted = granted,
                shouldShowRationale = shouldShowRationale,
                wasDenied = wasDenied,
            ),
            audio = level(
                permission = MediaPermissions.READ_MEDIA_AUDIO,
                granted = granted,
                shouldShowRationale = shouldShowRationale,
                wasDenied = wasDenied,
            ),
        )
    }

    private fun visual(
        sdkInt: Int,
        fullPermission: String,
        granted: Set<String>,
        shouldShowRationale: (String) -> Boolean,
        wasDenied: (String) -> Boolean,
    ): PermissionState {
        if (fullPermission in granted) return PermissionState.Full
        // Checked before "denied". A partial grant leaves the full permission
        // ungranted, and rationale is often false, which would otherwise look
        // like a permanent denial.
        if (
            sdkInt >= ApiLevel.UPSIDE_DOWN_CAKE &&
            MediaPermissions.READ_MEDIA_VISUAL_USER_SELECTED in granted
        ) {
            return PermissionState.Partial
        }
        return level(fullPermission, granted, shouldShowRationale, wasDenied)
    }

    private fun level(
        permission: String,
        granted: Set<String>,
        shouldShowRationale: (String) -> Boolean,
        wasDenied: (String) -> Boolean,
    ): PermissionState {
        if (permission in granted) return PermissionState.Full
        // The system still offers the dialog after one "Don't allow".
        if (shouldShowRationale(permission)) return PermissionState.Denied
        return if (wasDenied(permission)) PermissionState.PermanentlyDenied else PermissionState.Denied
    }
}
