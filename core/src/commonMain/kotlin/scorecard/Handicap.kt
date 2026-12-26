package scorecard

import kotlin.math.floor

/** How a format's handicap allowance is applied (Rules of Handicapping, Appendix C). */
enum class AppliedTo { EACH_PLAYER, DIFFERENCE_TO_LOWEST, TEAM_RULE }

/**
 * Game formats with the recommended allowance of the Rules of Handicapping (R&A and USGA, 2024).
 * Team rules that are not a plain percentage (foursomes, greensomes, scramble) are listed but not computed.
 */
enum class GameFormat(val allowancePct: Int, val appliedTo: AppliedTo, val matchPlay: Boolean = false) {
    STROKE_PLAY(95, AppliedTo.EACH_PLAYER),
    STABLEFORD(95, AppliedTo.EACH_PLAYER),
    PAR_BOGEY(95, AppliedTo.EACH_PLAYER),
    MAXIMUM_SCORE(95, AppliedTo.EACH_PLAYER),
    FOURBALL_STROKE_PLAY(85, AppliedTo.EACH_PLAYER),
    FOURBALL_STABLEFORD(85, AppliedTo.EACH_PLAYER),
    FOURBALL_PAR_BOGEY(90, AppliedTo.EACH_PLAYER),
    MATCH_PLAY(100, AppliedTo.DIFFERENCE_TO_LOWEST, matchPlay = true),
    FOURBALL_MATCH_PLAY(90, AppliedTo.DIFFERENCE_TO_LOWEST, matchPlay = true),
    FOURSOMES(50, AppliedTo.TEAM_RULE, matchPlay = true),
    GREENSOMES(60, AppliedTo.TEAM_RULE),
    SCRAMBLE(25, AppliedTo.TEAM_RULE),
}

object Handicap {
    /** Rounds to the nearest whole number, .5 upwards (so -4.5 becomes -4), as the Rules do. */
    internal fun roundHalfUp(x: Double): Int = floor(x + 0.5).toInt()

    fun courseHandicap(index: Double, slope: Int, courseRating: Double, par: Int): Int =
        roundHalfUp(index * slope / 113.0 + (courseRating - par))

    /**
     * Playing handicaps for each player of a format, from their course handicaps.
     * - EACH_PLAYER: allowance% of each course handicap.
     * - DIFFERENCE_TO_LOWEST: allowance% of the difference to the lowest course handicap.
     * Team rules are not supported and throw.
     */
    fun playingHandicaps(format: GameFormat, courseHandicaps: List<Int>): List<Int> = when (format.appliedTo) {
        AppliedTo.EACH_PLAYER -> courseHandicaps.map { roundHalfUp(it * format.allowancePct / 100.0) }
        AppliedTo.DIFFERENCE_TO_LOWEST -> {
            val low = courseHandicaps.min()
            courseHandicaps.map { roundHalfUp((it - low) * format.allowancePct / 100.0) }
        }
        AppliedTo.TEAM_RULE -> throw UnsupportedOperationException("${format.name} is a team rule, not implemented yet")
    }

    /**
     * Handicap strokes a player gets on a hole. A plus handicap (negative) gives strokes back,
     * starting from the easiest hole (highest stroke index), and the result is negative.
     */
    fun strokesReceived(playingHandicap: Int, strokeIndex: Int, holes: Int = 18): Int {
        val n = if (playingHandicap >= 0) playingHandicap else -playingHandicap
        val base = n / holes
        val rem = n % holes
        return if (playingHandicap >= 0) base + if (strokeIndex <= rem) 1 else 0
        else -(base + if (strokeIndex > holes - rem) 1 else 0)
    }
}
