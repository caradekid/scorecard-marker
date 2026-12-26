package scorecard

import kotlinx.serialization.Serializable

@Serializable
enum class Decision {
    /** Every check that applies passed, every cell is covered by one, and the photo was read often enough: register without bothering the player. */
    ACCEPT,
    /** Nothing contradicts the card, but something could not be verified. Register and show a note. */
    ACCEPT_WITH_FLAG,
    /** A check failed or a cell is unreadable: nothing is registered until the player answers. */
    ASK,
}

/** Why a question is asked. Stable: build the UI and the translations on this, never on the English [Question.reason]. */
@Serializable
enum class QuestionCode {
    /** The two readings found a different number of holes or players: every row is asked. Offer a retake. */
    CARD_DISAGREEMENT,
    /** The row does not have one cell per hole. */
    ROW_LENGTH,
    /** A blank or unreadable cell. */
    BLANK_CELL,
    /** A nine does not add up and one digit would fix it: [Question.suggestion] has it. */
    SUM_MISMATCH_DIGIT,
    /** A nine does not add up: which is right, the sum or the printed figure ([Question.options])? */
    SUM_MISMATCH,
    /** Another check of the card failed: [Question.check] says which. */
    CHECK_FAILED,
    /** Two readings differ on one stroke cell. */
    READINGS_DISAGREE_CELL,
    /** Two readings differ on a printed figure. */
    READINGS_DISAGREE_FIGURE,
    /** The reader doubts the row as a whole: retake the photo or enter the row by hand. */
    ROW_DOUBTED,
    /** One doubtful cell that no passing printed total covers. */
    LOW_CONFIDENCE_CELL,
    /** Many doubtful cells that no printed total covers: retake the photo or enter the row by hand. */
    MANY_UNCLEAR_CELLS,
}

/** Why a row carries a note. Aligned one to one with [RowDecision.notes]. */
@Serializable
enum class NoteCode { CHECK_WARNING, NOT_COVERED_BY_TOTAL, PAR_ROW_NOT_READ, PAR_DISPUTED, READ_ONCE }

/** One thing to ask the player, phrased so a single tap answers it. */
@Serializable
data class Question(
    val player: String,
    val holes: List<Int>,
    val options: List<Int>? = null,
    val reason: String,
    val suggestion: Map<Int, Int> = emptyMap(),
    val code: QuestionCode,
    /** For [QuestionCode.CHECK_FAILED]: the check that failed. */
    val check: Code? = null,
)

@Serializable
data class RowDecision(
    val player: String,
    val decision: Decision,
    /** What was read, untouched. Corrections only happen through the player's answers. */
    val strokes: List<Int?>,
    val questions: List<Question> = emptyList(),
    val notes: List<String> = emptyList(),
    /** One code per entry of [notes], same order. */
    val noteCodes: List<NoteCode> = emptyList(),
)

/**
 * Decides, per player row, whether to register, register with a note, or ask. It never corrects a number by itself:
 * the best guess is offered as a suggestion inside a question.
 */
object Policy {
    const val MIN_CONFIDENCE = 0.9
    /** More unclear cells than this in one row are asked as a single question (retake the photo). */
    const val MAX_CELL_QUESTIONS = 4

    /**
     * @param minReads independent readings of the photo needed before a row can be ACCEPT. Sums cannot see two misreads that
     * cancel inside a nine, so a row read once is at most ACCEPT_WITH_FLAG when this is 2. The default 1 keeps the plain
     * checks-only behaviour (used by the simulation and the unit tests); the CLI asks for 2.
     */
    fun decide(card: ScoreCard, minConfidence: Double = MIN_CONFIDENCE, minReads: Int = 1): List<RowDecision> {
        val report = CardValidator.validate(card)
        return card.players.map { decideRow(card, it, report, minConfidence, minReads) }
    }

    private fun decideRow(card: ScoreCard, p: PlayerRow, report: ValidationReport, minConf: Double, minReads: Int): RowDecision {
        val holes = card.course.holes
        if (card.disagreements.isNotEmpty()) {
            return RowDecision(p.name, Decision.ASK, p.strokes, card.disagreements.map { Question(p.name, emptyList(), null, "$it. Read the card again", code = QuestionCode.CARD_DISAGREEMENT) })
        }
        if (p.strokes.size != holes.size) {
            return RowDecision(p.name, Decision.ASK, p.strokes, listOf(Question(p.name, emptyList(), null, "The row has ${p.strokes.size} cells for ${holes.size} holes", code = QuestionCode.ROW_LENGTH)))
        }
        val qs = mutableListOf<Question>()
        val notes = mutableListOf<String>()
        val noteCodes = mutableListOf<NoteCode>()
        fun note(code: NoteCode, text: String) { notes += text; noteCodes += code }

        val blank = holes.indices.filter { p.strokes[it] == null }.map { holes[it].n }
        if (blank.isNotEmpty()) qs += Question(p.name, blank, null, "Blank or unreadable cell", code = QuestionCode.BLANK_CELL)

        val covered = coverage(holes, p)
        val diagnoses = Diagnoser.diagnose(card, p)
        val explained = mutableSetOf<String>()
        for (d in diagnoses) {
            explained += d.segment
            val digit = d.hypotheses.firstOrNull { it.cause == Cause.DIGIT_MISREAD && it.suggestion.isNotEmpty() }
            val top = d.hypotheses.first()
            qs += if (top.cause == Cause.DIGIT_MISREAD && digit != null && digit.holes.size == 1) {
                val h = digit.holes.first()
                Question(p.name, listOf(h), listOf(p.strokes[h - holes.first().n]!!, digit.suggestion.getValue(h)),
                    "The ${d.segment} adds up to ${d.sum}, the card says ${d.printed}. ${digit.detail}", digit.suggestion, QuestionCode.SUM_MISMATCH_DIGIT)
            } else {
                Question(p.name, emptyList(), listOf(d.sum, d.printed),
                    "The ${d.segment} adds up to ${d.sum}, the card says ${d.printed}. Which one is right?", digit?.suggestion.orEmpty(), QuestionCode.SUM_MISMATCH)
            }
        }

        report.errors.filter { it.player == p.name }.forEach { f ->
            val segmentHandled = when (f.code) {
                Code.SUM_FRONT -> "front nine" in explained
                Code.SUM_BACK -> "back nine" in explained
                else -> false
            }
            if (!segmentHandled && qs.none { it.reason.contains(f.message) })
                qs += Question(p.name, listOfNotNull(f.hole), null, f.message, code = QuestionCode.CHECK_FAILED, check = f.code)
        }

        // Two independent readings differ: this is the one signal that exposes misreads that cancel inside a nine.
        for (h in p.disputed) {
            val i = holes.indexOfFirst { it.n == h }
            if (i < 0 || qs.any { h in it.holes }) continue
            qs += Question(p.name, listOf(h), (listOfNotNull(p.strokes[i]) + p.alternatives.getOrNull(i).orEmpty()).distinct(),
                "Two independent readings of the photo disagree on this cell", code = QuestionCode.READINGS_DISAGREE_CELL)
        }
        for ((field, values) in p.disputedFigures) {
            qs += Question(p.name, emptyList(), values.filterNotNull().distinct(), "Two independent readings of the photo disagree on the printed $field", code = QuestionCode.READINGS_DISAGREE_FIGURE)
        }

        if (p.confidence.size == holes.size) {
            // A printed total that adds up covers an isolated doubtful cell, but not a row the reader doubts as a whole: columns
            // that slid over by one keep every sum intact. Seen on a small blurry photo (confidence 0.5 to 0.7 on all 18 cells,
            // both readings shifted the same way, the sums passed). Across 202 rows, those with every cell doubted were wrong
            // half the time; rows with a handful of doubts, almost never.
            val doubted = holes.indices.filter { p.strokes[it] != null && (p.confidence[it] ?: 1.0) < minConf }
            if (doubted.size > MAX_CELL_QUESTIONS)
                qs += Question(p.name, doubted.map { holes[it].n }, null,
                    "The reader doubts ${doubted.size} cells of this row and a printed total cannot rule out misplaced columns: retake the photo with the whole card in view, or enter this row by hand", code = QuestionCode.ROW_DOUBTED)
            val unclear = mutableListOf<Question>()
            for (i in holes.indices) {
                val c = p.confidence[i] ?: continue
                if (c >= minConf || p.strokes[i] == null) continue
                if (qs.any { holes[i].n in it.holes }) continue // already being asked about this cell
                val checked = covered[i] && diagnoses.none { diag -> holes[i].n in diag.hypotheses.flatMap { it.holes } }
                if (!checked || !segmentPasses(report, p, holes[i])) {
                    if (covered[i] && segmentPasses(report, p, holes[i])) continue
                    unclear += Question(p.name, listOf(holes[i].n), listOf(p.strokes[i]!!) + p.alternatives.getOrNull(i).orEmpty(),
                        "Low confidence (${(c * 100).toInt()}%) and no passing printed total covers this cell", code = QuestionCode.LOW_CONFIDENCE_CELL)
                }
            }
            // Many unclear cells in one row means a bad photo, not many separate doubts: ask once for a retake or manual entry.
            if (unclear.size > MAX_CELL_QUESTIONS)
                qs += Question(p.name, unclear.flatMap { it.holes }, null,
                    "${unclear.size} cells are unclear and no printed total covers them: retake the photo with the whole card in view, or enter this row by hand", code = QuestionCode.MANY_UNCLEAR_CELLS)
            else qs += unclear
        }

        val warns = report.warnings.filter { it.player == p.name }
        warns.forEach { note(NoteCode.CHECK_WARNING, "${it.code} hole ${it.hole ?: "-"}: ${it.message}") }
        val uncovered = holes.indices.filter { !covered[it] }.map { holes[it].n }
        if (uncovered.isNotEmpty()) note(NoteCode.NOT_COVERED_BY_TOTAL, "Not verified by any printed total: holes ${uncovered.joinToString()}")

        // A par row that was not read comes back as a default: every hole par 4 never happens on a real 18-hole card.
        if (!card.parFromCourseData && holes.size >= 9 && holes.map { it.par }.distinct().size == 1)
            note(NoteCode.PAR_ROW_NOT_READ, "Every hole has par ${holes.first().par}: the par row was probably not read. Net, Stableford and marks depend on it")
        if (card.disputedPars.isNotEmpty())
            note(NoteCode.PAR_DISPUTED, "Par differs between the two readings: " + card.disputedPars.entries.joinToString("; ") { (h, v) -> "hole $h (${v.joinToString(" or ")})" } +
                ". Net, Stableford and marks depend on it")
        if (card.reads < minReads) note(NoteCode.READ_ONCE, "Read once: two misreads that cancel inside a nine pass the sum checks and cannot be detected from one reading")
        val decision = when {
            qs.isNotEmpty() -> Decision.ASK
            notes.isNotEmpty() -> Decision.ACCEPT_WITH_FLAG
            else -> Decision.ACCEPT
        }
        return RowDecision(p.name, decision, p.strokes, qs, notes, noteCodes)
    }

    /** Which holes have a printed total that would expose a wrong cell. */
    private fun coverage(holes: List<Hole>, p: PlayerRow): List<Boolean> {
        val wholeCard = holes.size == 18 && p.total != null
        return holes.map { h ->
            (h.isFront() && (p.front != null || wholeCard)) || (h.isBack() && (p.back != null || wholeCard))
        }
    }

    private fun segmentPasses(report: ValidationReport, p: PlayerRow, h: Hole): Boolean {
        val bad = report.errors.any {
            it.player == p.name && (
                (h.isFront() && (it.code == Code.SUM_FRONT || it.code == Code.SUM_IMPOSSIBLE)) ||
                    (h.isBack() && (it.code == Code.SUM_BACK || it.code == Code.SUM_IMPOSSIBLE)) ||
                    it.code == Code.TOTAL)
        }
        return !bad
    }
}
