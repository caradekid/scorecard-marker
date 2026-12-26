package scorecard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PolicyTest {
    private fun card(name: String) = loadCard("../truth/$name")
    private fun byPlayer(c: ScoreCard) = Policy.decide(c).associateBy { it.player }

    @Test fun cleanUsCardIsAcceptedWithoutQuestions() {
        Policy.decide(card("us-4-player.json")).forEach {
            assertEquals(Decision.ACCEPT, it.decision, "${it.player}: ${it.notes} ${it.questions}")
        }
    }

    @Test fun santanderIsAcceptedWithAFlagForTheMark() {
        val d = Policy.decide(card("santander.json")).single()
        assertEquals(Decision.ACCEPT_WITH_FLAG, d.decision)
        assertTrue(d.notes.any { "MARK" in it }, d.notes.toString())
    }

    @Test fun vintageAsksOnlyForTheRowsThatFail() {
        val d = byPlayer(card("vintage-partial.json"))
        assertEquals(Decision.ACCEPT, d.getValue("D").decision)
        assertEquals(Decision.ACCEPT, d.getValue("E").decision)
        assertEquals(Decision.ASK, d.getValue("A").decision)
        assertEquals(Decision.ASK, d.getValue("B").decision)
        // A: holes add up to 55, card says 51: one tap between the two figures
        val q = d.getValue("A").questions.first()
        assertEquals(listOf(55, 51), q.options)
    }

    @Test fun neverCorrectsSilently() {
        val base = card("us-4-player.json")
        val p = base.players[0]
        val bad = p.copy(strokes = p.strokes.toMutableList().also { it[4] = 6 }, alternatives = List(18) { if (it == 4) listOf(3) else emptyList() })
        val d = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(bad))).single()
        assertEquals(Decision.ASK, d.decision)
        assertEquals(6, d.strokes[4], "the read value stays; the fix is only a suggestion")
        val q = d.questions.first()
        assertEquals(listOf(5), q.holes)
        assertEquals(listOf(6, 3), q.options)
        assertEquals(mapOf(5 to 3), q.suggestion)
    }

    @Test fun noPrintedTotalMeansFlagNotAccept() {
        val base = card("us-4-player.json")
        val p = base.players[0].copy(front = null, back = null, total = null, net = null, handicap = null)
        val d = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(p))).single()
        assertEquals(Decision.ACCEPT_WITH_FLAG, d.decision)
    }

    @Test fun printedFigureIsOddOneOutWhenTheOtherNineAndTotalAgree() {
        val base = card("us-4-player.json")
        val p = base.players[0].copy(front = 83) // truth 38; back 40 and total 78 are consistent with the holes
        val diag = Diagnoser.diagnose(ScoreCard(base.id, base.course, base.markConvention, listOf(p)), p).first { it.segment == "front nine" }
        assertEquals(Cause.PRINTED_FIGURE_MISREAD, diag.hypotheses.first().cause)
    }

    @Test fun simulationAccountsForEveryWrongRow() {
        val c = card("us-4-player.json")
        val s = Simulation.run(c, c.players[0], 0.05, 0.0, 500, kotlin.random.Random(1))
        assertNotNull(s)
        assertTrue(s.wrongRows > 0)
        assertTrue(s.silent + s.flagged <= s.wrongRows)
    }
}

class MoreCardsTest {
    private fun decide(name: String) = Policy.decide(loadCard("../truth/$name")).associateBy { it.player }

    @Test fun cleanGreenCardIsAccepted() {
        decide("green-two-rows.json").values.forEach { assertEquals(Decision.ACCEPT, it.decision, "${it.player}: ${it.notes} ${it.questions}") }
    }

    @Test fun vintage1960sAllThreeRowsVerify() {
        decide("vintage-1960s.json").values.forEach { assertEquals(Decision.ACCEPT, it.decision, "${it.player}: ${it.notes} ${it.questions}") }
    }

    /** P2 hole 18 is an overwritten 5/6. With the 6 it first got, the back nine adds to 60 against a printed 59: the policy must ask. */
    @Test fun vintage1960sAsksWhenTheOverwrittenDigitIsReadAsSix() {
        val base = loadCard("../truth/vintage-1960s.json")
        val p2 = base.players[1]
        val misread = p2.copy(strokes = p2.strokes.toMutableList().also { it[17] = 6 })
        val d = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(misread))).single()
        assertEquals(Decision.ASK, d.decision)
        assertEquals(listOf(60, 59), d.questions.first().options)
    }

    /** Seen on a real partial photo: 14 separate "low confidence" questions for one row. A bad photo is one question. */
    @Test fun manyUnclearCellsInARowAreAskedOnce() {
        val base = loadCard("../truth/us-4-player.json")
        val p = base.players[0].copy(front = null, back = null, total = null,
            confidence = List(18) { 0.8 }, alternatives = List(18) { emptyList() })
        val d = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(p))).single()
        assertEquals(Decision.ASK, d.decision)
        assertEquals(1, d.questions.size, d.questions.toString())
        assertEquals(18, d.questions.single().holes.size)
        assertTrue("retake" in d.questions.single().reason)
    }

    @Test fun aFewUnclearCellsStayIndividualQuestions() {
        val base = loadCard("../truth/us-4-player.json")
        val p = base.players[0].copy(front = null, back = null, total = null,
            confidence = List(18) { if (it < 3) 0.8 else 0.95 }, alternatives = List(18) { emptyList() })
        val d = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(p))).single()
        assertEquals(3, d.questions.size, d.questions.toString())
    }

    /**
     * synth-hard-2-34 row C: the reader slid hole 3 to hole 5 over to the left (both readings the same), so every sum still
     * passed, but it had put 0.5 to 0.7 on every cell. A passing total must not waive a whole row of doubt.
     */
    @Test fun aRowTheReaderDoubtsAsAWholeIsAskedEvenWhenTheSumsPass() {
        val base = loadCard("../truth/us-4-player.json")
        val p = base.players[0]
        val shifted = p.strokes.toMutableList().also { val x = it.removeAt(2); it.add(5, x) } // same multiset: same sums
        val read = p.copy(strokes = shifted, confidence = List(18) { 0.6 }, alternatives = List(18) { emptyList() })
        val d = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(read))).single()
        assertEquals(Decision.ASK, d.decision, "${d.notes}")
        assertTrue(d.questions.any { "retake" in it.reason && it.holes.size == 18 }, d.questions.toString())
    }

    /** The waiver stays for what it is good at: a few doubtful cells with a passing printed total around them. */
    @Test fun aFewDoubtfulCellsCoveredByPassingTotalsStillAccept() {
        val base = loadCard("../truth/us-4-player.json")
        val p = base.players[0].copy(confidence = List(18) { if (it < 3) 0.6 else 0.95 }, alternatives = List(18) { emptyList() })
        val d = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(p))).single()
        assertEquals(Decision.ACCEPT, d.decision, "${d.notes} ${d.questions}")
    }

    /** synth-hard-2-34 again: both readings returned par 4 on all 18 holes as placeholders. */
    @Test fun aParRowOfAllTheSameValueIsFlagged() {
        val base = loadCard("../truth/us-4-player.json")
        val flat = base.course.copy(holes = base.course.holes.map { it.copy(par = 4) })
        val d = Policy.decide(ScoreCard(base.id, flat, base.markConvention, listOf(base.players[0]))).single()
        assertTrue(d.notes.any { "par row was probably not read" in it }, d.notes.toString())
        assertEquals(Decision.ACCEPT_WITH_FLAG, d.decision)
    }

    @Test fun aNormalParRowIsNotFlagged() {
        val d = Policy.decide(loadCard("../truth/us-4-player.json")).first()
        assertTrue(d.notes.none { "par row" in it }, d.notes.toString())
    }

    @Test fun everyQuestionAndNoteCarriesAStableCode() {
        val base = loadCard("../truth/us-4-player.json")
        val p = base.players[0]
        // one wrong digit in a nine: the sum fails and a single digit explains it
        val bad = p.copy(strokes = p.strokes.toMutableList().also { it[4] = 6 }, alternatives = List(18) { if (it == 4) listOf(3) else emptyList() })
        val sum = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(bad))).single()
        assertTrue(sum.questions.all { it.code == QuestionCode.SUM_MISMATCH_DIGIT || it.code == QuestionCode.SUM_MISMATCH || it.code == QuestionCode.CHECK_FAILED }, sum.questions.toString())
        assertTrue(sum.questions.any { it.code != QuestionCode.CHECK_FAILED }, sum.questions.toString())
        assertTrue(sum.questions.filter { it.code == QuestionCode.CHECK_FAILED }.all { it.check != null })

        // a blank cell
        val blank = p.copy(strokes = p.strokes.toMutableList().also { it[2] = null })
        val b = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(blank))).single()
        assertTrue(b.questions.any { it.code == QuestionCode.BLANK_CELL && it.holes == listOf(3) }, b.questions.toString())

        // the reader doubts the whole row
        val doubted = p.copy(confidence = List(18) { 0.6 })
        val d = Policy.decide(ScoreCard(base.id, base.course, base.markConvention, listOf(doubted))).single()
        assertEquals(listOf(QuestionCode.ROW_DOUBTED), d.questions.map { it.code })

        // two readings that differ on one cell, and a card read once
        val other = base.copy(players = base.players.map { r -> if (r.name == p.name) r.copy(strokes = r.strokes.toMutableList().also { it[0] = it[0]!! + 1 }) else r })
        val merged = Policy.decide(Consensus.merge(base, other).card, minReads = 2).first { it.player == p.name }
        assertTrue(merged.questions.any { it.code == QuestionCode.READINGS_DISAGREE_CELL && it.holes == listOf(1) }, merged.questions.toString())
        val once = Policy.decide(base, minReads = 2)
        once.forEach {
            assertEquals(it.notes.size, it.noteCodes.size)
            assertTrue(NoteCode.READ_ONCE in it.noteCodes)
        }

        // different number of holes between readings
        val shorter = base.copy(course = base.course.copy(holes = base.course.holes.take(12)), players = base.players.map { it.copy(strokes = it.strokes.take(12)) })
        Policy.decide(Consensus.merge(base, shorter).card, minReads = 2).forEach { r ->
            assertEquals(listOf(QuestionCode.CARD_DISAGREEMENT), r.questions.map { it.code })
        }
    }

    @Test fun codesSurviveJson() {
        val base = loadCard("../truth/us-4-player.json")
        val out = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(RowDecision.serializer()), Policy.decide(base, minReads = 2))
        assertTrue("\"noteCodes\":[\"READ_ONCE\"]" in out, out)
    }
}
