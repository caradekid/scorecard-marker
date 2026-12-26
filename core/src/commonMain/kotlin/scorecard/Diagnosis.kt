package scorecard

import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Why a nine does not add up to its printed figure. Three different people can be at fault. */
@Serializable
enum class Cause { DIGIT_MISREAD, PLAYER_ARITHMETIC, PRINTED_FIGURE_MISREAD }

@Serializable
data class Hypothesis(
    val cause: Cause,
    val holes: List<Int> = emptyList(),
    /** hole -> value that would make the nine add up. Offered as a default, never applied silently. */
    val suggestion: Map<Int, Int> = emptyMap(),
    val detail: String,
)

@Serializable
data class Diagnosis(val player: String, val segment: String, val sum: Int, val printed: Int, val hypotheses: List<Hypothesis>)

/**
 * The printed total is not ground truth: the reader can misread a digit of it, and the player can add wrongly.
 * So a mismatch yields ranked hypotheses, not a correction.
 */
object Diagnoser {
    private const val LOW = 0.9

    fun diagnose(card: ScoreCard, p: PlayerRow): List<Diagnosis> {
        val holes = card.course.holes
        if (p.strokes.size != holes.size) return emptyList()
        val rec = Reconciler.reconcile(card, p)
        return listOfNotNull(
            one("front nine", holes, p, { it.isFront() }, p.front, p.back, rec),
            one("back nine", holes, p, { it.isBack() }, p.back, p.front, rec),
        )
    }

    private fun one(
        label: String, holes: List<Hole>, p: PlayerRow, inSeg: (Hole) -> Boolean,
        printed: Int?, otherPrinted: Int?, rec: List<SegmentResult>,
    ): Diagnosis? {
        if (printed == null) return null
        val idx = holes.indices.filter { inSeg(holes[it]) }
        if (idx.isEmpty() || idx.any { p.strokes[it] == null }) return null
        val sum = idx.sumOf { p.strokes[it]!! }
        if (sum == printed) return null
        val gap = printed - sum

        val digit = mutableListOf<Hypothesis>()
        val r = rec.firstOrNull { it.label == label }
        if (r != null && (r.status == SegmentStatus.FIXED || r.status == SegmentStatus.AMBIGUOUS)) {
            r.candidates.take(3).forEach { cand ->
                val changed = idx.indices.filter { cand[it] != p.strokes[idx[it]] }
                digit += Hypothesis(
                    Cause.DIGIT_MISREAD,
                    holes = changed.map { holes[idx[it]].n },
                    suggestion = changed.associate { holes[idx[it]].n to cand[it] },
                    detail = "Reading " + changed.joinToString { "hole ${holes[idx[it]].n} as ${cand[it]} (not ${p.strokes[idx[it]]})" } + " makes the nine add up",
                )
            }
        } else if (p.confidence.size == holes.size) {
            val low = idx.filter { (p.confidence[it] ?: 1.0) < LOW }.map { holes[it].n }
            if (low.isNotEmpty()) digit += Hypothesis(Cause.DIGIT_MISREAD, holes = low, detail = "One of the low-confidence cells may be misread (no alternative was offered)")
        }

        val slip = if (abs(gap) == 10) " A difference of exactly 10 is a typical carry slip." else ""
        val arithmetic = Hypothesis(Cause.PLAYER_ARITHMETIC, detail = "Holes add up to $sum, the card says $printed (difference $gap).$slip")

        val otherAgrees = p.total != null && otherPrinted != null && sum + otherPrinted == p.total
        val printedHyp = Hypothesis(
            Cause.PRINTED_FIGURE_MISREAD,
            detail = if (otherAgrees) "This nine's holes plus the other nine's printed figure match the printed total, so this nine's printed figure is the odd one out"
            else "The printed figure may have been misread",
        )
        val ordered = when {
            otherAgrees -> listOf(printedHyp, arithmetic) + digit
            r?.status == SegmentStatus.FIXED -> digit + listOf(arithmetic, printedHyp)
            else -> listOf(arithmetic, printedHyp) + digit
        }
        return Diagnosis(p.name, label, sum, printed, ordered)
    }
}
