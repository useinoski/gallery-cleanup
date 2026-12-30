package com.useinoski.gallerycleanup.ui.home

/**
 * Drops taps that were aimed at a button which has just moved away.
 *
 * When a scan starts, Cancel takes the exact place of Start, and when it stops
 * the rows under it move. Without this, the second tap of a double tap on
 * Start cancels the scan, and the next ones reach whatever slides under the
 * finger. For [QUIET_MILLIS] after the swap a tap is ignored, and each ignored
 * tap starts the wait again, so a whole burst of taps counts as one.
 *
 * The first [onLayout] only records the state: a screen that opens during a
 * scan has not moved anything.
 */
internal class TapGuard(private val now: () -> Long) {
    private var running: Boolean? = null
    private var quietUntil = Long.MIN_VALUE

    fun onLayout(running: Boolean) {
        val before = this.running
        this.running = running
        if (before != null && before != running) quietUntil = now() + QUIET_MILLIS
    }

    fun tap(action: () -> Unit) {
        val time = now()
        if (time < quietUntil) {
            quietUntil = time + QUIET_MILLIS
            return
        }
        action()
    }

    companion object {
        const val QUIET_MILLIS = 700L
    }
}
