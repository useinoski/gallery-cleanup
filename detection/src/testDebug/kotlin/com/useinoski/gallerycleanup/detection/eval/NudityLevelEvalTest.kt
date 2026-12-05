package com.useinoski.gallerycleanup.detection.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NudityLevelEvalTest {
    @Test
    fun levelsAreRelaxedBalancedStrictAndStayOrdered() {
        assertEquals(listOf("relaxed", "balanced", "strict"), AppCutoffs.levels.map { it.level })
        assertEquals(listOf("relaxed", "balanced", "strict"), NudityLevelEval.targets.map { it.level })
        AppCutoffs.levels.forEach { assertTrue(it.immodest < it.sensitive) }
        val (relaxed, balanced, strict) = AppCutoffs.levels
        assertTrue(relaxed.sensitive > balanced.sensitive && balanced.sensitive > strict.sensitive)
        assertTrue(relaxed.immodest > balanced.immodest && balanced.immodest > strict.immodest)
    }

    @Test
    fun aScoreOnTheFloatCutoffCountsAsFlagged() {
        // A float cutoff such as 0.95f is 0.949999988 as a double, so the
        // comparison must use the float. Score exactly on Relaxed's cutoff.
        val cutoff = AppCutoffs.levels.first()
        val items = listOf(LabeledScore(1L, NudityLabel.EXPLICIT, cutoff.sensitive.toDouble()))
        val relaxed = NudityLevelEval.current(items, cutoff)
        assertEquals(1, relaxed.nudity.truePositive)
        assertEquals(0, relaxed.nudity.falseNegative)
    }

    @Test
    fun currentCountsEachListSeparately() {
        val cutoffs = LevelCutoffs("balanced", sensitive = 0.85f, immodest = 0.50f)
        val ids = LevelIds()
        val items = ids.photos(EvalHalf.TUNING, NudityLabel.EXPLICIT, 0.90, 3) +
            ids.photos(EvalHalf.HELD_OUT, NudityLabel.EXPLICIT, 0.60, 1) +
            ids.photos(EvalHalf.TUNING, NudityLabel.IMMODEST, 0.60, 2) +
            ids.photos(EvalHalf.TUNING, NudityLabel.IMMODEST, 0.90, 1) +
            ids.photos(EvalHalf.TUNING, NudityLabel.IMMODEST, 0.10, 1) +
            ids.photos(EvalHalf.HELD_OUT, NudityLabel.NOT_EXPLICIT, 0.70, 1) +
            ids.photos(EvalHalf.HELD_OUT, NudityLabel.NOT_EXPLICIT, 0.05, 9) +
            ids.photos(EvalHalf.TUNING, NudityLabel.NOT_EXPLICIT, null, 2) +
            ids.photos(EvalHalf.TUNING, NudityLabel.UNSURE, 0.99, 4)
        val result = NudityLevelEval.current(items, cutoffs)
        assertEquals(ConfusionCounts(truePositive = 3, falsePositive = 0, trueNegative = 10, falseNegative = 1), result.nudity)
        assertEquals(Share(4, 4), result.anyList.explicit)
        assertEquals(Share(3, 4), result.anyList.immodest)
        assertEquals(Share(1, 10), result.anyList.notExplicit)
        assertEquals(Share(1, 4), result.immodestInNudity)
    }

    @Test
    fun suggestionsArePickedOnTuningAndReadBackOnHeldOut() {
        val ids = LevelIds()
        val items = ids.photos(EvalHalf.TUNING, NudityLabel.EXPLICIT, 0.92, 20) +
            ids.photos(EvalHalf.TUNING, NudityLabel.IMMODEST, 0.62, 10) +
            ids.photos(EvalHalf.TUNING, NudityLabel.NOT_EXPLICIT, 0.03, 100) +
            ids.photos(EvalHalf.HELD_OUT, NudityLabel.EXPLICIT, 0.40, 5) +
            ids.photos(EvalHalf.HELD_OUT, NudityLabel.NOT_EXPLICIT, 0.03, 50)
        val balanced = NudityLevelEval.suggest(items, NudityLevelEval.targets[1])
        val pair = balanced.pair!!
        // Every value up to 0.90 has recall 1; ties go to the higher threshold.
        assertEquals(0.90, pair.sensitive, 1e-9)
        // Below 0.90, every value up to 0.60 catches all immodest with no false alarms.
        assertEquals(0.60, pair.immodest, 1e-9)
        assertEquals(1.0, pair.tuning.nudity.recall!!, 0.0)
        assertEquals(0.0, pair.heldOut.nudity.recall!!, 0.0)
        assertEquals(Share(0, 5), pair.heldOut.anyList.explicit)
        assertTrue(pair.immodest < pair.sensitive)
    }

    @Test
    fun balancedSuggestionMatchesTheMainGate() {
        val ids = LevelIds()
        val items = ids.photos(EvalHalf.TUNING, NudityLabel.EXPLICIT, 0.72, 9) +
            ids.photos(EvalHalf.TUNING, NudityLabel.EXPLICIT, 0.30, 1) +
            ids.photos(EvalHalf.TUNING, NudityLabel.NOT_EXPLICIT, 0.55, 1) +
            ids.photos(EvalHalf.TUNING, NudityLabel.NOT_EXPLICIT, 0.02, 99) +
            ids.photos(EvalHalf.TUNING, NudityLabel.IMMODEST, 0.45, 3)
        val report = NsfwEvalMetrics.report(items)
        val balanced = report.suggestions.first { it.target.level == "balanced" }
        assertEquals(report.choice!!.tuning.threshold, balanced.pair!!.sensitive, 0.0)
    }

    @Test
    fun noQualifyingCutoffGivesNoSuggestion() {
        val ids = LevelIds()
        val items = ids.photos(EvalHalf.TUNING, NudityLabel.EXPLICIT, 0.50, 5) +
            ids.photos(EvalHalf.TUNING, NudityLabel.NOT_EXPLICIT, 0.50, 5)
        NudityLevelEval.targets.forEach { target ->
            assertNull(NudityLevelEval.suggest(items, target).pair)
        }
        val summary = NsfwEvalMetrics.summary(NsfwEvalMetrics.report(items))
        assertTrue(summary.contains("relaxed: none, no grid value meets the rule"))
        assertTrue(summary.contains("strict: none, no grid value meets the rule"))
    }

    @Test
    fun withoutImmodestLabelsThereIsNoSuggestivePick() {
        val ids = LevelIds()
        val items = ids.photos(EvalHalf.TUNING, NudityLabel.EXPLICIT, 0.99, 10) +
            ids.photos(EvalHalf.TUNING, NudityLabel.NOT_EXPLICIT, 0.01, 100)
        assertNull(NudityLevelEval.suggest(items, NudityLevelEval.targets[1]).pair)
    }

    @Test
    fun summaryHasEveryLevelAndNoPhotoDetails() {
        val ids = LevelIds()
        val items = ids.photos(EvalHalf.TUNING, NudityLabel.EXPLICIT, 0.97, 10) +
            ids.photos(EvalHalf.TUNING, NudityLabel.IMMODEST, 0.61, 4) +
            ids.photos(EvalHalf.TUNING, NudityLabel.NOT_EXPLICIT, 0.02, 100) +
            listOf(LabeledScore(424242424242L, NudityLabel.EXPLICIT, 0.123456789))
        val summary = NsfwEvalMetrics.summary(NsfwEvalMetrics.report(items))
        assertTrue(summary.contains("Strictness levels, app cutoffs today"))
        assertTrue(summary.contains("nudity list at 0.93"))
        assertTrue(summary.contains("either list at 0.50"))
        assertTrue(summary.contains("Suggested cutoffs"))
        assertTrue(summary.contains("balanced: nudity "))
        assertFalse(summary.contains("424242424242"))
        assertFalse(summary.contains("0.123456789"))
    }
}

private class LevelIds {
    private var next = 1L

    fun photos(half: EvalHalf, label: NudityLabel, score: Double?, count: Int): List<LabeledScore> {
        val ids = ArrayList<Long>(count)
        while (ids.size < count) {
            val id = next++
            if (NsfwEvalMetrics.half(id) == half) ids += id
        }
        return ids.map { LabeledScore(it, label, score) }
    }
}
