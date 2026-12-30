package com.useinoski.gallerycleanup.permission

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.useinoski.gallerycleanup.media.MediaPermissions
import com.useinoski.gallerycleanup.media.PermissionDenials
import com.useinoski.gallerycleanup.media.PermissionStatusResolver
import com.useinoski.gallerycleanup.model.LibraryAccess
import com.useinoski.gallerycleanup.prefs.DeniedPermissionStore

/**
 * Reads the device and delegates the decision to [PermissionStatusResolver].
 * Holds an Activity only because `shouldShowRequestPermissionRationale` needs one.
 * The ViewModel must not keep this object: a ViewModel outlives the Activity
 * across rotation, and a stored Activity leaks.
 *
 * Call [onRequest] right before a permission request and [onResult] with its
 * answer, before the next [snapshot].
 */
class DevicePermissionReader(
    private val activity: Activity,
    private val denials: DeniedPermissionStore,
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
) {
    /** Null when no request is open, or when the activity was recreated under the dialog. */
    private var requestedAt: Long? = null

    fun snapshot(): LibraryAccess {
        val granted = MediaPermissions.all.filter { permission ->
            ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED
        }.toSet()
        val shouldShowRationale = { permission: String ->
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        }
        val denied = PermissionDenials.afterReading(denials.deniedPermissions(), granted, shouldShowRationale)
        denials.setDeniedPermissions(denied)
        return PermissionStatusResolver.resolve(
            sdkInt = Build.VERSION.SDK_INT,
            granted = granted,
            shouldShowRationale = shouldShowRationale,
            wasDenied = denied::contains,
        )
    }

    fun onRequest() {
        requestedAt = elapsedMillis()
    }

    /** [permissions] may include granted ones; the next [snapshot] drops those. */
    fun onResult(permissions: Set<String>) {
        val startedAt = requestedAt ?: return
        requestedAt = null
        denials.setDeniedPermissions(
            PermissionDenials.afterRequest(
                denied = denials.deniedPermissions(),
                answered = permissions,
                tookMillis = elapsedMillis() - startedAt,
            ),
        )
    }
}
