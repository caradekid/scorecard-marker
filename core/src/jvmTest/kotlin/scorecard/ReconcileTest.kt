package scorecard

import kotlin.test.Test
import kotlin.test.assertEquals

class ReconcileTest {
    private val holes = List(18) { Hole(it + 1, 4) }
    private val course = Course("synthetic", holes)

    private fun card(p: PlayerRow) = ScoreCard("syn", course, players = listOf(p))

    private val truth = listOf(4, 5, 4, 3, 6, 4, 5, 4, 4, 4, 4, 5, 3, 4, 6, 4, 4, 5)

    @Test fun consistentRowIsLeftAlone() {
        val p = PlayerRow("a", truth, front = 39, back = 39, total = 78)
        val r = Reconciler.reconcile(card(p), p)
        assertEquals(listOf(SegmentStatus.CONSISTENT, SegmentStatus.CONSISTENT), r.map { it.status })
    }

    @Test fun misreadDigitFixedFromAlternative() {
        val bad = truth.toMutableList<Int?>().also { it[4] = 8 }
        val alts = List(18) { if (it == 4) listOf(6) else emptyList() }
        val p = PlayerRow("a", bad, alternatives = alts, front = 39, back = 39, total = 78)
        val front = Reconciler.reconcile(card(p), p).first()
        assertEquals(SegmentStatus.FIXED, front.status)
        assertEquals(6, front.strokes[4])
    }

    @Test fun twoEquallyGoodFixesAreAmbiguous() {
        val bad = truth.toMutableList<Int?>().also { it[4] = 8; it[5] = 8 }
        val alts = List(18) { if (it == 4 || it == 5) listOf(6, 4) else emptyList() }
        // printed front 39 needs sum 39: truth[4]=6, truth[5]=4 (10 together); 8+8=16 so we need -6 total
        val p = PlayerRow("a", bad, alternatives = alts, front = 39, back = 39, total = 78)
        val front = Reconciler.reconcile(card(p), p).first()
        // 6+4 and 4+6 both give 10, so the solution is not unique
        assertEquals(SegmentStatus.AMBIGUOUS, front.status)
    }

    @Test fun noAlternativesIsUnsolvable() {
        val bad = truth.toMutableList<Int?>().also { it[4] = 8 }
        val p = PlayerRow("a", bad, front = 39, back = 39, total = 78)
        assertEquals(SegmentStatus.UNSOLVABLE, Reconciler.reconcile(card(p), p).first().status)
    }
}
