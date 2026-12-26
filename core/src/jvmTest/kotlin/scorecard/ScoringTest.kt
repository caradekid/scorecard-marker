package scorecard

import kotlin.test.Test
import kotlin.test.assertEquals

class ScoringTest {
    @Test fun stableford() {
        assertEquals(2, Scoring.stablefordPoints(strokes = 4, par = 4, received = 0))
        assertEquals(3, Scoring.stablefordPoints(strokes = 4, par = 4, received = 1))
        assertEquals(0, Scoring.stablefordPoints(strokes = 7, par = 4, received = 0))
        assertEquals(3, Scoring.stablefordPoints(strokes = 3, par = 4, received = 0))
    }
}
