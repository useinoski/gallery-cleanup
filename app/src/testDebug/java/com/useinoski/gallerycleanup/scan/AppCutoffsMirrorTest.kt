package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.detection.eval.AppCutoffs
import com.useinoski.gallerycleanup.settings.NudityStrictness
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The debug labeler in `:detection` cannot see this module, so it keeps
 * copies of the scan's cutoffs and decode size. This fails when they drift,
 * which would make the accuracy check judge different numbers than the scan.
 */
class AppCutoffsMirrorTest {
    @Test
    fun labelerLevelsMatchFlagPolicy() {
        assertEquals(NudityStrictness.entries.map { it.id }, AppCutoffs.levels.map { it.level })
        AppCutoffs.levels.forEach { copy ->
            val app = FlagPolicy.thresholds(NudityStrictness.fromId(copy.level))
            assertEquals(copy.level, app.sensitive, copy.sensitive, 0f)
            assertEquals(copy.level, app.immodest, copy.immodest, 0f)
        }
    }

    @Test
    fun labelerScoresAtTheScanDecodeSize() {
        assertEquals(BitmapDecode.MAX_LONG_SIDE_PX, AppCutoffs.SCAN_LONG_SIDE_PX)
    }
}
