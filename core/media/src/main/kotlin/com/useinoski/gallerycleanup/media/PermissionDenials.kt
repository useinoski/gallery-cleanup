package com.useinoski.gallerycleanup.media

/**
 * Works out which permissions the user has said no to.
 *
 * Android does not report this. `shouldShowRequestPermissionRationale` is
 * false before the first question, after a question the user closed with Back,
 * and once the system stops asking. It is true only in between: after one
 * "Don't allow", while the dialog can still be shown. So a rationale seen once
 * is the proof of a no, and [PermissionStatusResolver] can read a later false
 * as permanent.
 *
 * Both functions take the stored set and return the new one.
 */
object PermissionDenials {
    /**
     * A request that ends sooner than this showed no dialog: the system
     * refused it on its own. Measured: under 100 ms on a Galaxy A56 with
     * Android 16 and under 20 ms on Android 17. With a dialog, a script that
     * pressed Back at once still needed 430 ms. Losing window focus is not
     * a usable sign, because the A56 loses it without a dialog too.
     */
    const val NO_DIALOG_MILLIS: Long = 500

    /**
     * After any fresh reading of the system. A permission that can be read
     * again starts over, so a later question the user closes is not taken for
     * a refusal. Selected photos count as reading both photo permissions.
     */
    fun afterReading(
        denied: Set<String>,
        granted: Set<String>,
        shouldShowRationale: (String) -> Boolean,
    ): Set<String> {
        val readable = if (MediaPermissions.READ_MEDIA_VISUAL_USER_SELECTED in granted) {
            granted + MediaPermissions.READ_MEDIA_IMAGES + MediaPermissions.READ_MEDIA_VIDEO
        } else {
            granted
        }
        return denied + MediaPermissions.all.filter(shouldShowRationale) - readable
    }

    /**
     * After a permission request returned [answered]. This catches a permanent
     * refusal with no rationale before it, such as one made before an update
     * of Tahir. Without it the Allow button would do nothing when tapped.
     *
     * [answered] is what the system returned. After Back it is empty on
     * Android 16 but lists every permission on Android 17, so an answer alone
     * does not prove a refusal. That is why the time decides.
     */
    fun afterRequest(denied: Set<String>, answered: Collection<String>, tookMillis: Long): Set<String> =
        if (tookMillis < NO_DIALOG_MILLIS) denied + answered else denied
}
