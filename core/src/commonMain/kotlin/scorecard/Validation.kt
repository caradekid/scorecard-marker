package scorecard

import kotlinx.serialization.Serializable

enum class Severity { ERROR, WARN }

@Serializable
enum class Code {
    RANGE, SUM_FRONT, SUM_BACK, SUM_IMPOSSIBLE, TOTAL, NET, CUMULATIVE, MARK, GIR,
    PUTTS_GT_STROKES, PUTTS_SUM, FAIRWAY_ON_PAR3, LENGTH,
}

data class Finding(val code: Code, val severity: Severity, val player: String, val hole: Int?, val message: String)

data class ValidationReport(val card: String, val findings: List<Finding>) {
    val errors get() = findings.filter { it.severity == Severity.ERROR }
    val warnings get() = findings.filter { it.severity == Severity.WARN }

    /** A row is trusted when nothing on it contradicts the card's own arithmetic. */
    fun trusted(player: String) = errors.none { it.player == player }
}

/**
 * Cross-checks a transcribed card against rules the card itself must obey. None of this needs
 * a model: sums, running totals, GIR versus strokes and putts, and the player's own marks
 * give independent evidence about which cells were misread.
 */
object CardValidator {
    private const val MAX_PLAUSIBLE = 15

    fun validate(card: ScoreCard): ValidationReport {
        val out = mutableListOf<Finding>()
        for (p in card.players) out += validateRow(card, p)
        return ValidationReport(card.id, out)
    }

    private fun validateRow(card: ScoreCard, p: PlayerRow): List<Finding> {
        val f = mutableListOf<Finding>()
        val holes = card.course.holes
        fun err(c: Code, h: Int?, m: String) = f.add(Finding(c, Severity.ERROR, p.name, h, m))
        fun warn(c: Code, h: Int?, m: String) = f.add(Finding(c, Severity.WARN, p.name, h, m))

        if (p.strokes.size != holes.size) {
            err(Code.LENGTH, null, "strokes has ${p.strokes.size} cells for ${holes.size} holes")
            return f
        }

        p.strokes.forEachIndexed { i, s ->
            if (s != null && (s < 1 || s > MAX_PLAUSIBLE)) {
                if (s < 1) err(Code.RANGE, holes[i].n, "strokes $s is impossible")
                else warn(Code.RANGE, holes[i].n, "strokes $s is unusually high")
            }
        }

        segment(holes, p.strokes, { it.isFront() }, p.front, Code.SUM_FRONT, "front nine", p.name, f)
        segment(holes, p.strokes, { it.isBack() }, p.back, Code.SUM_BACK, "back nine", p.name, f)

        if (p.front != null && p.back != null && p.total != null && p.front + p.back != p.total)
            err(Code.TOTAL, null, "front ${p.front} + back ${p.back} = ${p.front + p.back}, card says total ${p.total}")
        if (holes.size == 18 && p.total != null && (p.front == null || p.back == null) && p.strokes.all { it != null }) {
            val all = p.strokes.sumOf { it!! }
            if (all != p.total) err(Code.TOTAL, null, "holes add up to $all, card says total ${p.total}")
        }
        if (p.handicap != null && p.total != null && p.net != null && p.total - p.handicap != p.net)
            err(Code.NET, null, "total ${p.total} - handicap ${p.handicap} = ${p.total - p.handicap}, card says net ${p.net}")

        if (p.cumulative.isNotEmpty() && p.cumulative.size == holes.size) {
            var run = 0
            var known = true
            for (i in holes.indices) {
                val s = p.strokes[i]
                if (s == null) { known = false; continue }
                if (!known) { run = Int.MIN_VALUE; continue }
                run += s - holes[i].par
                val printed = p.cumulative[i]
                if (printed != null && run != Int.MIN_VALUE && printed != run)
                    err(Code.CUMULATIVE, holes[i].n, "running total to par is $run, card says $printed")
            }
        }

        if (p.marks.size == holes.size) {
            for (i in holes.indices) {
                val m = p.marks[i] ?: continue
                val s = p.strokes[i] ?: continue
                val rel = card.markConvention[m] ?: continue
                val d = s - holes[i].par
                val ok = when (rel) {
                    Relation.UNDER_PAR -> d < 0
                    Relation.BOGEY -> d == 1
                    Relation.DOUBLE_OR_WORSE -> d >= 2
                    Relation.OVER_PAR -> d >= 1
                }
                if (!ok) warn(Code.MARK, holes[i].n, "$m means $rel here, but $s on a par ${holes[i].par} is ${signed(d)}")
            }
        }

        if (p.putts.size == holes.size) {
            for (i in holes.indices) {
                val s = p.strokes[i] ?: continue
                val pu = p.putts[i] ?: continue
                if (pu > s) err(Code.PUTTS_GT_STROKES, holes[i].n, "$pu putts is more than $s strokes")
                val g = p.gir.getOrNull(i)
                if (g != null && pu > 0) {
                    val toGreen = s - pu
                    val regulation = toGreen <= holes[i].par - 2
                    if (g != regulation) warn(
                        Code.GIR, holes[i].n,
                        "GIR=$g, but $toGreen strokes to the green on a par ${holes[i].par} means regulation=$regulation",
                    )
                }
            }
            sumCheck(p.putts, holes, { it.isFront() }, p.puttsFront, "front putts", p, f)
            sumCheck(p.putts, holes, { it.isBack() }, p.puttsBack, "back putts", p, f)
            if (p.puttsFront != null && p.puttsBack != null && p.puttsTotal != null && p.puttsFront + p.puttsBack != p.puttsTotal)
                err(Code.PUTTS_SUM, null, "putts ${p.puttsFront} + ${p.puttsBack} != ${p.puttsTotal}")
        }

        if (p.fairway.size == holes.size) {
            for (i in holes.indices)
                if (holes[i].par == 3 && p.fairway[i] != null) warn(Code.FAIRWAY_ON_PAR3, holes[i].n, "fairway mark on a par 3")
        }
        return f
    }

    /** Sum of one nine against the printed figure, tolerant of blank cells. */
    private fun segment(
        holes: List<Hole>, strokes: List<Int?>, inSeg: (Hole) -> Boolean, printed: Int?,
        code: Code, label: String, player: String, f: MutableList<Finding>,
    ) {
        if (printed == null) return
        val idx = holes.indices.filter { inSeg(holes[it]) }
        if (idx.isEmpty()) return
        val known = idx.mapNotNull { strokes[it] }
        val blanks = idx.size - known.size
        val sum = known.sum()
        if (blanks == 0) {
            if (sum != printed) f.add(Finding(code, Severity.ERROR, player, null, "$label adds up to $sum, card says $printed"))
        } else if (sum + blanks > printed || sum + blanks * MAX_PLAUSIBLE < printed) {
            f.add(Finding(Code.SUM_IMPOSSIBLE, Severity.ERROR, player, null,
                "$label: the $blanks blank cell(s) cannot make $printed (readable cells add up to $sum)"))
        }
    }

    private fun sumCheck(
        v: List<Int?>, holes: List<Hole>, inSeg: (Hole) -> Boolean, printed: Int?, label: String,
        p: PlayerRow, f: MutableList<Finding>,
    ) {
        if (printed == null) return
        val idx = holes.indices.filter { inSeg(holes[it]) }
        val cells = idx.map { v[it] }
        if (cells.any { it == null }) return
        val sum = cells.sumOf { it!! }
        if (sum != printed) f.add(Finding(Code.PUTTS_SUM, Severity.ERROR, p.name, null, "$label add up to $sum, card says $printed"))
    }

    private fun signed(d: Int) = if (d > 0) "+$d" else if (d == 0) "E" else "$d"
}
