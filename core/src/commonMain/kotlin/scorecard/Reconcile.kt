package scorecard

enum class SegmentStatus { CONSISTENT, FIXED, AMBIGUOUS, UNSOLVABLE, UNCHECKABLE }

data class SegmentResult(
    val label: String,
    val status: SegmentStatus,
    /** The accepted reading for each hole of the nine (only for CONSISTENT and FIXED). */
    val strokes: List<Int?>,
    /** Candidate readings that satisfy the printed total, best first (for FIXED and AMBIGUOUS). */
    val candidates: List<List<Int>> = emptyList(),
)

/**
 * Uses the printed OUT/IN totals as a checksum. If the primary readings do not add up, it looks for the
 * smallest set of swaps to the alternative readings that does. Exactly one best solution means FIXED;
 * several equally good ones means AMBIGUOUS and a person must choose. It never invents a digit that the reader
 * did not offer as an alternative, except for a single blank cell, which it may derive from the total.
 */
object Reconciler {
    private const val BLANK_PENALTY = 5
    private const val MAX_CHANGES = 3

    fun reconcile(card: ScoreCard, p: PlayerRow): List<SegmentResult> {
        val holes = card.course.holes
        return listOf(
            segment("front nine", holes, p, { it.isFront() }, p.front),
            segment("back nine", holes, p, { it.isBack() }, p.back),
        ).filterNotNull()
    }

    private fun segment(label: String, holes: List<Hole>, p: PlayerRow, inSeg: (Hole) -> Boolean, printed: Int?): SegmentResult? {
        val idx = holes.indices.filter { inSeg(holes[it]) }
        if (idx.isEmpty()) return null
        val primary = idx.map { p.strokes[it] }
        if (printed == null) return SegmentResult(label, SegmentStatus.UNCHECKABLE, primary)
        if (primary.all { it != null } && primary.sumOf { it!! } == printed) return SegmentResult(label, SegmentStatus.CONSISTENT, primary)

        val options: List<List<Pair<Int, Int>>> = idx.mapIndexed { k, i ->
            val first = primary[k]
            val alts = p.alternatives.getOrNull(i).orEmpty()
            buildList {
                if (first != null) add(first to 0)
                alts.forEachIndexed { r, v -> if (first == null || v != first) add(v to r + 1) }
                if (first == null && alts.isEmpty()) for (v in 1..12) add(v to BLANK_PENALTY)
            }
        }
        val found = mutableListOf<Pair<Int, List<Int>>>()
        fun walk(k: Int, sum: Int, cost: Int, changes: Int, acc: List<Int>) {
            if (changes > MAX_CHANGES || sum > printed) return
            if (k == options.size) {
                if (sum == printed) found += cost to acc
                return
            }
            for ((v, c) in options[k]) {
                val changed = if (c == 0) 0 else 1
                walk(k + 1, sum + v, cost + c, changes + changed, acc + v)
            }
        }
        walk(0, 0, 0, 0, emptyList())
        if (found.isEmpty()) return SegmentResult(label, SegmentStatus.UNSOLVABLE, primary)
        val sorted = found.sortedBy { it.first }
        val best = sorted.first().first
        val top = sorted.filter { it.first == best }.map { it.second }
        return if (top.size == 1) SegmentResult(label, SegmentStatus.FIXED, top[0], sorted.map { it.second }.take(5))
        else SegmentResult(label, SegmentStatus.AMBIGUOUS, primary, top.take(5))
    }
}
