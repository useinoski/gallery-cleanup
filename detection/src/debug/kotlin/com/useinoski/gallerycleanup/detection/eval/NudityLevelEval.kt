package com.useinoski.gallerycleanup.detection.eval

import java.util.Locale

/**
 * How each strictness level does on the labeled photos, and which cutoff
 * pair the labels suggest for it.
 *
 * Current numbers ([current]) use every scored photo, because nothing here
 * was tuned on them. Suggestions ([suggest]) are picked on the tuning half
 * and then read back on the held-out half, like the main gate.
 *
 * The Nudity cutoff for a level is the grid value with the highest recall
 * whose precision and false-positive rate meet that level's [LevelTarget].
 * Balanced uses the main gate's rule, so its suggestion matches
 * [NsfwEvalReport.choice].
 *
 * The Suggestive cutoff is a grid value below that Nudity cutoff. Among the
 * values that flag at most [LevelTarget.maxNotExplicitFlagged] of the
 * not-explicit photos into either list, it is the one that catches the most
 * immodest photos. Ties go to the higher cutoff.
 */
internal object NudityLevelEval {
    val targets: List<LevelTarget> = listOf(
        LevelTarget("relaxed", minPrecision = 0.97, maxFalsePositiveRate = 0.01, maxNotExplicitFlagged = 0.05),
        LevelTarget(
            "balanced",
            minPrecision = NsfwEvalMetrics.MIN_PRECISION,
            maxFalsePositiveRate = NsfwEvalMetrics.MAX_FALSE_POSITIVE_RATE,
            maxNotExplicitFlagged = 0.10,
        ),
        LevelTarget("strict", minPrecision = 0.80, maxFalsePositiveRate = 0.05, maxNotExplicitFlagged = 0.20),
    )

    fun current(items: List<LabeledScore>, cutoffs: LevelCutoffs): LevelResult {
        val sensitive = cutoffs.sensitive.toDouble()
        val immodest = cutoffs.immodest.toDouble()
        return LevelResult(
            cutoffs = cutoffs,
            nudity = confusionAt(items, sensitive),
            anyList = anyListAt(items, immodest),
            immodestInNudity = anyListAt(items, sensitive).immodest,
        )
    }

    fun suggest(items: List<LabeledScore>, target: LevelTarget): LevelSuggestion {
        val tuning = items.filter { NsfwEvalMetrics.half(it.mediaId) == EvalHalf.TUNING }
        val heldOut = items.filter { NsfwEvalMetrics.half(it.mediaId) == EvalHalf.HELD_OUT }
        val counts = NsfwEvalMetrics.countsOf(tuning.map { it.label })
        val nudityRows = NsfwEvalMetrics.thresholds.map { GateRow(it, counts, confusionAt(tuning, it)) }
        val nudity = NsfwEvalMetrics.selectThreshold(
            nudityRows,
            target.minPrecision,
            target.maxFalsePositiveRate,
        )?.threshold ?: return LevelSuggestion(target, null)

        val immodest = NsfwEvalMetrics.thresholds
            .filter { it < nudity }
            .map { it to anyListAt(tuning, it) }
            .filter { (_, any) ->
                val rate = any.notExplicit.share
                rate != null && rate <= target.maxNotExplicitFlagged && any.immodest.share != null
            }
            .maxWithOrNull(compareBy<Pair<Double, AnyListCounts>> { it.second.immodest.share }.thenBy { it.first })
            ?.first
            ?: return LevelSuggestion(target, null)

        return LevelSuggestion(
            target = target,
            pair = SuggestedPair(
                sensitive = nudity,
                immodest = immodest,
                tuning = PairCheck(confusionAt(tuning, nudity), anyListAt(tuning, immodest)),
                heldOut = PairCheck(confusionAt(heldOut, nudity), anyListAt(heldOut, immodest)),
            ),
        )
    }
}

internal data class LevelTarget(
    val level: String,
    val minPrecision: Double,
    val maxFalsePositiveRate: Double,
    val maxNotExplicitFlagged: Double,
)

/** [flagged] of [scored] photos with one label scored at or above a cutoff. */
internal data class Share(val flagged: Int, val scored: Int) {
    val share: Double? get() = if (scored == 0) null else flagged.toDouble() / scored
}

/** Photos that land in either list: score at or above the Suggestive cutoff. */
internal data class AnyListCounts(
    val explicit: Share,
    val immodest: Share,
    val notExplicit: Share,
)

internal data class LevelResult(
    val cutoffs: LevelCutoffs,
    val nudity: ConfusionCounts,
    val anyList: AnyListCounts,
    /** Immodest photos that would sit in the Nudity list, not Suggestive. */
    val immodestInNudity: Share,
)

internal data class PairCheck(
    val nudity: ConfusionCounts,
    val anyList: AnyListCounts,
)

internal data class SuggestedPair(
    val sensitive: Double,
    val immodest: Double,
    val tuning: PairCheck,
    val heldOut: PairCheck,
)

/** [pair] is null when no grid value meets the level's rule. */
internal data class LevelSuggestion(
    val target: LevelTarget,
    val pair: SuggestedPair?,
)

internal fun StringBuilder.appendLevels(report: NsfwEvalReport) {
    appendLine("Strictness levels, app cutoffs today (all labeled photos)")
    report.levels.forEach { result ->
        val cutoffs = result.cutoffs
        appendLine("  ${cutoffs.level}")
        appendLine(
            "    nudity list at ${formatCutoff(cutoffs.sensitive)}  " + formatConfusion(result.nudity),
        )
        appendLine(
            "    either list at ${formatCutoff(cutoffs.immodest)}  " + formatAnyList(result.anyList),
        )
        appendLine("    immodest in nudity list ${formatShare(result.immodestInNudity)}")
    }
    appendLine()
    appendLine("Suggested cutoffs (picked on the tuning half, checked on held-out)")
    report.suggestions.forEach { suggestion ->
        val target = suggestion.target
        appendLine(
            "  ${target.level} rule: nudity precision >= ${formatRate(target.minPrecision)} and " +
                "fpr <= ${formatRate(target.maxFalsePositiveRate)}, highest recall; " +
                "not explicit in either list <= ${formatRate(target.maxNotExplicitFlagged)}, " +
                "most immodest caught",
        )
        val pair = suggestion.pair
        if (pair == null) {
            appendLine("  ${target.level}: none, no grid value meets the rule")
        } else {
            appendLine(
                "  ${target.level}: nudity ${formatThreshold(pair.sensitive)}  " +
                    "suggestive ${formatThreshold(pair.immodest)}",
            )
            appendLine("    tuning:   ${formatCheck(pair.tuning)}")
            appendLine("    held-out: ${formatCheck(pair.heldOut)}")
        }
    }
}

private fun confusionAt(items: List<LabeledScore>, threshold: Double): ConfusionCounts {
    var truePositive = 0
    var falsePositive = 0
    var trueNegative = 0
    var falseNegative = 0
    for (item in items) {
        val score = item.nsfwScore ?: continue
        val flagged = score >= threshold
        when (item.label) {
            NudityLabel.EXPLICIT -> if (flagged) truePositive++ else falseNegative++
            NudityLabel.NOT_EXPLICIT -> if (flagged) falsePositive++ else trueNegative++
            NudityLabel.UNSURE, NudityLabel.IMMODEST -> Unit
        }
    }
    return ConfusionCounts(truePositive, falsePositive, trueNegative, falseNegative)
}

private fun anyListAt(items: List<LabeledScore>, threshold: Double): AnyListCounts {
    fun shareOf(label: NudityLabel): Share {
        val scores = items.filter { it.label == label }.mapNotNull { it.nsfwScore }
        return Share(flagged = scores.count { it >= threshold }, scored = scores.size)
    }
    return AnyListCounts(
        explicit = shareOf(NudityLabel.EXPLICIT),
        immodest = shareOf(NudityLabel.IMMODEST),
        notExplicit = shareOf(NudityLabel.NOT_EXPLICIT),
    )
}

private fun formatCutoff(cutoff: Float): String = String.format(Locale.US, "%.2f", cutoff)

private fun formatShare(share: Share): String = "${share.flagged}/${share.scored}"

private fun formatConfusion(confusion: ConfusionCounts): String = String.format(
    Locale.US,
    "precision %s  recall %s  fpr %s  tp %d  fp %d  tn %d  fn %d",
    formatRate(confusion.precision),
    formatRate(confusion.recall),
    formatRate(confusion.falsePositiveRate),
    confusion.truePositive,
    confusion.falsePositive,
    confusion.trueNegative,
    confusion.falseNegative,
)

private fun formatAnyList(any: AnyListCounts): String =
    "explicit ${formatShare(any.explicit)}  immodest ${formatShare(any.immodest)}  " +
        "not explicit ${formatShare(any.notExplicit)}"

private fun formatCheck(check: PairCheck): String =
    "nudity ${formatConfusion(check.nudity)}; either list ${formatAnyList(check.anyList)}"
