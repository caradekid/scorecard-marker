package scorecard

/**
 * Replaces the par and stroke index read from the photo with the ones the app already knows for that course.
 *
 * Why: a club system knows its course. The par row is printed small and both readers get a hole or two wrong on real photos,
 * and net, Stableford and marks all depend on it. Taking par from course data removes that source of doubt; the strokes are
 * still exactly what was read.
 *
 * Holes are matched by number, so a card with holes 1 to 9 of an 18-hole course works. A hole on the card that the course
 * does not have means the wrong course or a misread hole row: that becomes a card-level disagreement and every row is asked.
 */
object KnownCourse {
    /** [parDifferences]: holes where the photo said one par and the course data another: hole -> [read, known]. */
    data class Result(val card: ScoreCard, val parDifferences: Map<Int, List<Int>>)

    fun apply(card: ScoreCard, known: Course): Result {
        val byNumber = known.holes.associateBy { it.n }
        val unknown = card.course.holes.map { it.n }.filter { it !in byNumber }
        if (unknown.isNotEmpty() || card.course.holes.map { it.n }.distinct().size != card.course.holes.size) {
            val why = if (unknown.isNotEmpty()) "The card has holes ${unknown.joinToString()} that the course ${known.name} does not have"
            else "The card repeats a hole number"
            return Result(card.copy(disagreements = card.disagreements + why), emptyMap())
        }
        val diffs = card.course.holes.filter { it.par != byNumber.getValue(it.n).par }
            .associate { it.n to listOf(it.par, byNumber.getValue(it.n).par) }
        val holes = card.course.holes.map { byNumber.getValue(it.n) }
        return Result(card.copy(course = Course(known.name, holes), disputedPars = emptyMap(), parFromCourseData = true), diffs)
    }
}
