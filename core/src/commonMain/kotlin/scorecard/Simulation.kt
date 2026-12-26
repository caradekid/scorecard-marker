package scorecard

import kotlin.random.Random

data class SimStats(
    val rows: Int,
    val wrongRows: Int,
    /** Wrong row registered as ACCEPT: nobody was told. */
    val silent: Int,
    /** Wrong row registered as ACCEPT_WITH_FLAG: the player saw a note. */
    val flagged: Int,
    val cleanRows: Int,
    /** Clean row that still triggered a question. */
    val falseAlarms: Int,
    val accepted: Int,
) {
    operator fun plus(o: SimStats) = SimStats(
        rows + o.rows, wrongRows + o.wrongRows, silent + o.silent, flagged + o.flagged,
        cleanRows + o.cleanRows, falseAlarms + o.falseAlarms, accepted + o.accepted,
    )
}

/**
 * Measures how often the checks let a misread through. It corrupts a known-good row the way a reader plausibly would
 * (confusable digits, now and then a misread printed total) and runs the policy. This measures the checks, not any model:
 * real reader errors may be more or less friendly than this noise.
 */
object Simulation {
    private val confusions = mapOf(
        1 to listOf(7), 7 to listOf(1), 4 to listOf(9), 9 to listOf(4), 6 to listOf(8, 5),
        8 to listOf(6, 3), 3 to listOf(5, 8), 5 to listOf(3, 6), 2 to listOf(7),
    )

    /**
     * @param cellError chance that a stroke cell (and each printed figure) is misread
     * @param knowsDoubt chance that a misread cell comes with the true value as an alternative and low confidence
     * @param reads 1 = one reading judged by the checks alone; 2 = two readings merged by [Consensus], judged with minReads = 2
     * @param repeatRate only for reads = 2: chance that the second reading repeats the first one's misread on the same cell
     *   (0 = fully independent readings, 1 = the second reading is a copy of the first). The real value is unknown and is
     *   what a double-read run on real photos measures.
     */
    fun run(
        card: ScoreCard, truth: PlayerRow, cellError: Double, knowsDoubt: Double, trials: Int, rng: Random,
        reads: Int = 1, repeatRate: Double = 0.0,
    ): SimStats {
        val tStrokes = truth.strokes.map { it ?: return SimStats(0, 0, 0, 0, 0, 0, 0) }
        var wrong = 0; var silent = 0; var flagged = 0; var clean = 0; var alarms = 0; var accepted = 0

        fun misread(x: Int?): Int? = x?.let { if (rng.nextDouble() < cellError) it + listOf(1, -1, 10, -10)[rng.nextInt(4)] else it }

        /** One simulated reading. [prior] is the first reading when this is the second one. */
        fun readOnce(prior: PlayerRow?): Pair<PlayerRow, Boolean> {
            val read = tStrokes.toMutableList()
            val alts = MutableList<List<Int>>(read.size) { emptyList() }
            val conf = MutableList<Double?>(read.size) { 0.95 }
            var corrupted = false
            for (i in read.indices) {
                val v = tStrokes[i]
                val priorWrong = prior != null && prior.strokes[i] != v
                if (priorWrong && rng.nextDouble() < repeatRate) {
                    read[i] = prior!!.strokes[i]!!
                    corrupted = true
                } else if (rng.nextDouble() < cellError) {
                    val options = confusions[v] ?: listOfNotNull(v + 1, if (v > 1) v - 1 else null)
                    read[i] = options[rng.nextInt(options.size)]
                    corrupted = true
                    if (rng.nextDouble() < knowsDoubt) { alts[i] = listOf(v); conf[i] = 0.4 }
                } else if (rng.nextDouble() < 0.05) {
                    alts[i] = listOf((confusions[v] ?: listOf(v + 1)).first()); conf[i] = 0.5
                }
            }
            fun fig(t: Int?, p: Int?) = if (prior != null && p != t && rng.nextDouble() < repeatRate) p else misread(t)
            val row = truth.copy(
                strokes = read, alternatives = alts, confidence = conf,
                front = fig(truth.front, prior?.front), back = fig(truth.back, prior?.back), total = fig(truth.total, prior?.total),
            )
            return row to corrupted
        }

        repeat(trials) {
            val (first, firstCorrupt) = readOnce(null)
            val row: PlayerRow
            val cardToJudge: ScoreCard
            val corrupted: Boolean
            val untouched: Boolean
            if (reads == 1) {
                row = first; corrupted = firstCorrupt
                untouched = row.front == truth.front && row.back == truth.back && row.total == truth.total
                cardToJudge = ScoreCard(card.id, card.course, card.markConvention, listOf(row))
            } else {
                val (second, secondCorrupt) = readOnce(first)
                val merged = Consensus.merge(
                    ScoreCard(card.id, card.course, card.markConvention, listOf(first)),
                    ScoreCard(card.id, card.course, card.markConvention, listOf(second)),
                ).card
                row = merged.players.single(); cardToJudge = merged
                corrupted = row.strokes != tStrokes
                untouched = !firstCorrupt && !secondCorrupt &&
                    first.front == truth.front && first.back == truth.back && first.total == truth.total &&
                    second.front == truth.front && second.back == truth.back && second.total == truth.total
            }
            val d = Policy.decide(cardToJudge, minReads = reads).first()
            if (corrupted) {
                wrong++
                if (d.decision == Decision.ACCEPT) silent++
                if (d.decision == Decision.ACCEPT_WITH_FLAG) flagged++
            } else if (untouched) {
                clean++
                if (d.decision == Decision.ASK) alarms++
            }
            if (d.decision != Decision.ASK) accepted++
        }
        return SimStats(trials, wrong, silent, flagged, clean, alarms, accepted)
    }
}
