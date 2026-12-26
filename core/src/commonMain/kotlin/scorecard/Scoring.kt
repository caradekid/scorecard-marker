package scorecard

import kotlin.math.max
import kotlin.math.min

enum class HoleResult { WIN_A, HALVED, WIN_B }

object Scoring {
    /** Net double bogey: par + 2 + handicap strokes received. The maximum hole score once a Handicap Index exists. */
    fun netDoubleBogey(par: Int, received: Int): Int = par + 2 + received

    /** Before a Handicap Index has been established the maximum hole score is par + 5. */
    fun maxHoleScoreWithoutIndex(par: Int): Int = par + 5

    /** The hole score that counts for handicap purposes. */
    fun adjustedHoleScore(strokes: Int, par: Int, received: Int, hasIndex: Boolean = true): Int =
        min(strokes, if (hasIndex) netDoubleBogey(par, received) else maxHoleScoreWithoutIndex(par))

    /** Stableford: net par = 2, net birdie = 3, net bogey = 1, net double bogey or worse = 0. */
    fun stablefordPoints(strokes: Int, par: Int, received: Int): Int = max(0, 2 - (strokes - received - par))

    /** Par/Bogey (and v-par): +1 if net better than par, 0 if equal, -1 if worse. */
    fun parBogey(strokes: Int, par: Int, received: Int): Int = (par - (strokes - received)).coerceIn(-1, 1)

    fun matchPlayHole(netA: Int, netB: Int): HoleResult = when {
        netA < netB -> HoleResult.WIN_A
        netA > netB -> HoleResult.WIN_B
        else -> HoleResult.HALVED
    }
}
