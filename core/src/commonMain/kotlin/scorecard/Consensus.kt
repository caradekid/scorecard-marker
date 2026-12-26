package scorecard

/**
 * Merges two independent readings of the same photo into one card.
 *
 * Why: the sum checks cannot see two misreads that cancel inside a nine (a 5 read as 4 and a 4 read as 5 in the same
 * nine adds up the same). Two readings that were produced independently rarely repeat the same mistake, so a cell
 * where they differ is the signal. Nothing is chosen here: the first reading's value stays, the second's goes to
 * `alternatives`, the cell is marked `disputed` and [Policy] asks the player about it.
 *
 * Limit: if both readings make the same mistake, nothing differs and the merge cannot know.
 */
object Consensus {
    data class Result(val card: ScoreCard, val cellsCompared: Int, val cellsDisputed: Int)

    fun merge(a: ScoreCard, b: ScoreCard): Result {
        val disagreements = mutableListOf<String>()
        val notes = (a.notes + b.notes).toMutableList()
        var holesMismatch = false
        val parDisputes = mutableMapOf<Int, List<Int>>()
        if (a.course.holes.size != b.course.holes.size) {
            holesMismatch = true
            disagreements += "The two readings found ${a.course.holes.size} and ${b.course.holes.size} holes"
        } else {
            // A different par does not make the strokes untrustworthy: it is recorded per hole and the strokes are still compared.
            a.course.holes.indices.filter { a.course.holes[it].par != b.course.holes[it].par }
                .forEach { parDisputes[a.course.holes[it].n] = listOf(a.course.holes[it].par, b.course.holes[it].par) }
        }
        if (a.players.size != b.players.size) disagreements += "The two readings found ${a.players.size} and ${b.players.size} players"

        var compared = 0
        var disputedCells = 0
        val rows = a.players.mapIndexed { i, pa ->
            val pb = b.players.singleOrNull { norm(it.name) == norm(pa.name) } ?: b.players.getOrNull(i).takeIf { a.players.size == b.players.size }
            if (pb == null) {
                disagreements += "Player ${pa.name} appears in one reading only"
                pa
            } else if (holesMismatch) {
                pa
            } else {
                val m = mergeRow(a.course.holes, pa, pb, notes)
                compared += m.second; disputedCells += m.first.disputed.size
                m.first
            }
        }
        val convention = mergeConvention(a.markConvention, b.markConvention, notes)
        return Result(ScoreCard(a.id, a.course, convention, rows, notes.distinct(), reads = 2, disagreements = disagreements, disputedPars = parDisputes,
            imageQuality = mergeQuality(a.imageQuality, b.imageQuality)), compared, disputedCells)
    }

    /** The worse judgement wins: one reader finding the photo poor is enough to say so. */
    private fun mergeQuality(a: ImageQuality?, b: ImageQuality?): ImageQuality? = when {
        a == null -> b
        b == null -> a
        else -> ImageQuality(maxOf(a.legibility, b.legibility), (a.issues + b.issues).distinct())
    }

    private fun norm(s: String) = s.trim().lowercase()

    private fun mergeConvention(a: Map<Mark, Relation>, b: Map<Mark, Relation>, notes: MutableList<String>): Map<Mark, Relation> {
        val conflict = a.keys.intersect(b.keys).filter { a[it] != b[it] }
        if (conflict.isNotEmpty()) notes += "The two readings disagree on what the mark ${conflict.joinToString()} means, so it is ignored"
        return (a + b).filterKeys { it !in conflict }
    }

    /** Returns the merged row and how many stroke cells were compared. */
    private fun mergeRow(holes: List<Hole>, a: PlayerRow, b: PlayerRow, notes: MutableList<String>): Pair<PlayerRow, Int> {
        if (a.strokes.size != holes.size || b.strokes.size != holes.size) {
            notes += "${a.name}: the readings have different numbers of cells, so none could be compared"
            return a.copy(disputed = holes.map { it.n }) to 0
        }
        val disputed = mutableListOf<Int>()
        val alts = holes.indices.map { i ->
            val va = a.strokes[i]; val vb = b.strokes[i]
            val ownA = a.alternatives.getOrNull(i).orEmpty(); val ownB = b.alternatives.getOrNull(i).orEmpty()
            val other = if (vb != null && vb != va) listOf(vb) else emptyList()
            if (va != vb) disputed += holes[i].n
            (other + ownA + ownB).filter { it != va }.distinct()
        }
        val conf: List<Double?> = holes.indices.map { i ->
            val ca = a.confidence.getOrNull(i); val cb = b.confidence.getOrNull(i)
            if (a.strokes[i] != b.strokes[i]) 0.0
            else listOfNotNull(ca, cb).minOrNull()
        }.let { if (a.confidence.isEmpty() && b.confidence.isEmpty()) emptyList() else it }

        fun <T> secondary(name: String, la: List<T?>, lb: List<T?>): List<T?> = when {
            la.isEmpty() -> lb
            lb.isEmpty() -> la
            la.size != lb.size -> { notes += "${a.name}: $name has different lengths in the two readings, so it is ignored"; emptyList() }
            else -> la.indices.map { i ->
                if (la[i] == lb[i]) la[i] else { notes += "${a.name}: $name of hole ${holes.getOrNull(i)?.n ?: (i + 1)} differs between readings, so it is ignored"; null }
            }
        }

        val figures = mutableMapOf<String, List<Int?>>()
        fun figure(name: String, va: Int?, vb: Int?): Int? = when {
            va == null -> vb
            vb == null || va == vb -> va
            else -> { figures[name] = listOf(va, vb); va }
        }
        val merged = a.copy(
            alternatives = alts, confidence = conf,
            marks = secondary("marks", a.marks, b.marks), putts = secondary("putts", a.putts, b.putts),
            gir = secondary("gir", a.gir, b.gir), fairway = secondary("fairway", a.fairway, b.fairway),
            cumulative = secondary("cumulative", a.cumulative, b.cumulative),
            front = figure("out", a.front, b.front), back = figure("in", a.back, b.back), total = figure("total", a.total, b.total),
            handicap = figure("handicap", a.handicap, b.handicap), net = figure("net", a.net, b.net),
            puttsFront = figure("puttsFront", a.puttsFront, b.puttsFront), puttsBack = figure("puttsBack", a.puttsBack, b.puttsBack),
            puttsTotal = figure("puttsTotal", a.puttsTotal, b.puttsTotal),
            disputed = disputed, disputedFigures = figures,
        )
        return merged to holes.size
    }
}
