package scorecard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConsensusTest {
    private val base = loadCard("../truth/us-4-player.json")
    private fun only(name: String, row: PlayerRow) = ScoreCard(base.id, base.course, base.markConvention, listOf(row))
    private fun player(name: String) = base.players.first { it.name == name }
    private fun swap(row: PlayerRow, vararg changes: Pair<Int, Int>) =
        row.copy(strokes = row.strokes.toMutableList().also { s -> changes.forEach { (hole, v) -> s[hole - 1] = v } })

    /** The failure measured on a real photo: 5 read as 4 and 4 as 5 in the same nine. The sums still add up. */
    @Test fun cancellingMisreadIsInvisibleToTheSumsFromOneReading() {
        val m = player("M")
        val wrong = swap(m, 13 to m.strokes[12]!! + 1, 18 to m.strokes[17]!! - 1)
        assertEquals(emptyList(), CardValidator.validate(only("M", wrong)).errors.filter { it.code == Code.SUM_BACK })
        val d = Policy.decide(only("M", wrong)).single()
        assertEquals(Decision.ACCEPT, d.decision, "this is the limit of single-read checking")
    }

    @Test fun twoReadingsThatDisagreeAskEvenWhenTheSumsPass() {
        val m = player("M")
        val read1 = swap(m, 13 to m.strokes[12]!! + 1, 18 to m.strokes[17]!! - 1)
        val merged = Consensus.merge(only("M", read1), only("M", m))
        val row = merged.card.players.single()
        assertEquals(listOf(13, 18), row.disputed)
        assertEquals(2, merged.card.reads)
        val d = Policy.decide(merged.card, minReads = 2).single()
        assertEquals(Decision.ASK, d.decision)
        assertEquals(listOf(13, 18), d.questions.flatMap { it.holes }.sorted())
        val q13 = d.questions.first { 13 in it.holes }
        assertEquals(listOf(m.strokes[12]!! + 1, m.strokes[12]!!), q13.options, "read value first, the other reading second")
        assertEquals(read1.strokes, d.strokes, "nothing is corrected: the first reading stays")
    }

    @Test fun readingsThatAgreeAreAcceptedAndNothingIsDisputed() {
        val merged = Consensus.merge(base, base)
        assertEquals(0, merged.cellsDisputed)
        assertEquals(72, merged.cellsCompared)
        Policy.decide(merged.card, minReads = 2).forEach { assertEquals(Decision.ACCEPT, it.decision, "${it.player}: ${it.notes} ${it.questions}") }
    }

    @Test fun sameMistakeTwiceIsStillInvisible() {
        val m = player("M")
        val wrong = swap(m, 13 to m.strokes[12]!! + 1, 18 to m.strokes[17]!! - 1)
        val merged = Consensus.merge(only("M", wrong), only("M", wrong))
        assertEquals(Decision.ACCEPT, Policy.decide(merged.card, minReads = 2).single().decision,
            "documented limit: a mistake both readings repeat cannot be seen")
    }

    @Test fun aRowReadOnceCannotBeAcceptedWhenTwoReadsAreRequired() {
        val d = Policy.decide(base, minReads = 2)
        d.forEach {
            assertEquals(Decision.ACCEPT_WITH_FLAG, it.decision)
            assertTrue(it.notes.any { n -> n.startsWith("Read once") })
        }
    }

    @Test fun printedFigureThatDiffersIsAskedNotGuessed() {
        val m = player("M")
        val merged = Consensus.merge(only("M", m), only("M", m.copy(front = (m.front ?: 0) + 1)))
        val row = merged.card.players.single()
        assertEquals(m.front, row.front, "first reading kept")
        assertEquals(listOf(m.front, m.front!! + 1), row.disputedFigures["out"])
        val d = Policy.decide(merged.card, minReads = 2).single()
        assertEquals(Decision.ASK, d.decision)
        assertTrue(d.questions.any { "printed out" in it.reason })
    }

    @Test fun disagreeingPlayerCountsAskEveryRow() {
        val other = ScoreCard(base.id, base.course, base.markConvention, base.players.drop(1))
        val merged = Consensus.merge(base, other)
        assertTrue(merged.card.disagreements.isNotEmpty())
        Policy.decide(merged.card, minReads = 2).forEach { assertEquals(Decision.ASK, it.decision) }
    }

    /** Seen on real photos: each reader got the par of a hole or two wrong. That must not stop the strokes from being compared. */
    @Test fun aDifferentParIsFlaggedPerHoleAndStrokesAreStillCompared() {
        val holes = base.course.holes.map { if (it.n == 2 || it.n == 17) it.copy(par = it.par + 1) else it }
        val readA = ScoreCard(base.id, base.course.copy(holes = holes), base.markConvention, base.players)
        val merged = Consensus.merge(readA, base)
        assertEquals(72, merged.cellsCompared)
        assertEquals(setOf(2, 17), merged.card.disputedPars.keys)
        val d = Policy.decide(merged.card, minReads = 2)
        assertTrue(d.none { it.decision == Decision.ASK }, d.toString())
        d.forEach { r -> assertTrue(r.notes.any { "Par differs" in it && "hole 2" in it }, r.notes.toString()) }
    }

    @Test fun aDifferentNumberOfHolesAsksEveryRow() {
        val front = ScoreCard(base.id, base.course.copy(holes = base.course.holes.take(9)), base.markConvention, base.players)
        Policy.decide(Consensus.merge(front, base).card, minReads = 2).forEach { assertEquals(Decision.ASK, it.decision) }
    }

    @Test fun confidenceOfADisputedCellIsZeroAndDoubtFromEitherReadingIsKept() {
        val m = player("M")
        val a = m.copy(confidence = List(18) { 0.95 }, alternatives = List(18) { if (it == 2) listOf(5) else emptyList() })
        val b = m.copy(confidence = List(18) { if (it == 6) 0.5 else 0.95 })
        val row = Consensus.merge(only("M", a), only("M", b)).card.players.single()
        assertEquals(listOf(5), row.alternatives[2])
        assertEquals(0.5, row.confidence[6])
    }

    @Test fun theWorseImageQualityWinsAndIssuesAreJoined() {
        val base = loadCard("../truth/us-4-player.json")
        val a = base.copy(imageQuality = ImageQuality(Legibility.GOOD, listOf("ANGLE")))
        val b = base.copy(imageQuality = ImageQuality(Legibility.POOR, listOf("BLUR", "ANGLE")))
        assertEquals(ImageQuality(Legibility.POOR, listOf("ANGLE", "BLUR")), Consensus.merge(a, b).card.imageQuality)
        assertEquals(ImageQuality(Legibility.POOR, listOf("BLUR", "ANGLE")), Consensus.merge(base, b).card.imageQuality)
        assertEquals(null, Consensus.merge(base, base).card.imageQuality)
        // recorded only: the decisions do not change with it
        assertEquals(Policy.decide(Consensus.merge(base, base).card, minReads = 2), Policy.decide(Consensus.merge(a, b).card, minReads = 2))
    }
}
