package scorecard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownCourseTest {
    private val base = loadCard("../truth/us-4-player.json")

    @Test fun parComesFromTheCourseAndStrokesAreUntouched() {
        val misread = base.copy(course = base.course.copy(holes = base.course.holes.map { if (it.n == 2) it.copy(par = it.par + 1) else it }))
        val r = KnownCourse.apply(misread, base.course)
        assertEquals(base.course.holes, r.card.course.holes)
        assertEquals(mapOf(2 to listOf(base.course.holes[1].par + 1, base.course.holes[1].par)), r.parDifferences)
        assertEquals(base.players.map { it.strokes }, r.card.players.map { it.strokes })
        assertTrue(r.card.parFromCourseData)
    }

    @Test fun aParDisputeBetweenReadingsNoLongerFlagsTheRow() {
        val other = base.copy(course = base.course.copy(holes = base.course.holes.map { if (it.n == 4) it.copy(par = it.par + 1) else it }))
        val merged = Consensus.merge(base, other).card
        assertTrue(Policy.decide(merged, minReads = 2).all { NoteCode.PAR_DISPUTED in it.noteCodes })
        val fixed = KnownCourse.apply(merged, base.course).card
        Policy.decide(fixed, minReads = 2).forEach { assertEquals(Decision.ACCEPT, it.decision, "${it.notes} ${it.questions}") }
    }

    @Test fun aPlaceholderParRowIsReplacedAndNotFlagged() {
        val flat = base.copy(course = base.course.copy(holes = base.course.holes.map { it.copy(par = 4) }))
        assertTrue(Policy.decide(flat).all { NoteCode.PAR_ROW_NOT_READ in it.noteCodes })
        assertTrue(Policy.decide(KnownCourse.apply(flat, base.course).card).none { NoteCode.PAR_ROW_NOT_READ in it.noteCodes })
    }

    @Test fun aNineHoleCardOfAnEighteenHoleCourseMatchesByHoleNumber() {
        val back = base.copy(course = base.course.copy(holes = base.course.holes.drop(9)), players = base.players.map { PlayerRow(it.name, it.strokes.drop(9)) })
        val r = KnownCourse.apply(back, base.course)
        assertEquals((10..18).toList(), r.card.course.holes.map { it.n })
        assertTrue(r.card.disagreements.isEmpty())
    }

    @Test fun aHoleTheCourseDoesNotHaveAsksEveryRow() {
        val nine = Course("Nine", base.course.holes.take(9))
        val r = KnownCourse.apply(base, nine)
        assertTrue(r.card.disagreements.single().startsWith("The card has holes 10"))
        Policy.decide(r.card).forEach { assertEquals(listOf(QuestionCode.CARD_DISAGREEMENT), it.questions.map { q -> q.code }) }
    }
}
