package com.useinoski.gallerycleanup.data

/**
 * An item the user kept. [sensitive] is true when any of its lists is
 * blurred, so the page of kept items can blur it too.
 */
data class KeptResult(val result: ScanResult, val sensitive: Boolean)
