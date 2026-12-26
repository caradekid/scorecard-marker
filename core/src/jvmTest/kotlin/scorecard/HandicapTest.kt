package scorecard

import kotlin.test.Test
import kotlin.test.assertEquals

class HandicapTest {
    @Test fun roundHalfUp() {
        assertEquals(1, Handicap.roundHalfUp(0.5))
        assertEquals(0, Handicap.roundHalfUp(0.49))
        assertEquals(0, Handicap.roundHalfUp(-0.5))
        assertEquals(-1, Handicap.roundHalfUp(-0.51))
    }

    @Test fun courseHandicap() {
        // 15.0 * 130/113 + (71.2 - 72) = 17.256 - 0.8 = 16.456 -> 16
        assertEquals(16, Handicap.courseHandicap(15.0, 130, 71.2, 72))
        // scratch on a standard course
        assertEquals(0, Handicap.courseHandicap(0.0, 113, 72.0, 72))
    }

    @Test fun strokesReceived() {
        assertEquals(1, Handicap.strokesReceived(18, 18))
        assertEquals(2, Handicap.strokesReceived(20, 2))
        assertEquals(1, Handicap.strokesReceived(20, 3))
        assertEquals(0, Handicap.strokesReceived(10, 11))
        assertEquals(1, Handicap.strokesReceived(10, 10))
    }

    @Test fun plusHandicapGivesStrokesBack() {
        assertEquals(-1, Handicap.strokesReceived(-2, 18))
        assertEquals(-1, Handicap.strokesReceived(-2, 17))
        assertEquals(0, Handicap.strokesReceived(-2, 16))
    }
}
