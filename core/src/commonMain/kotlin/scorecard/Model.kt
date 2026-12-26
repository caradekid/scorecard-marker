package scorecard

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One hole of a course. [si] is the stroke index (1 = hardest), when the card prints it. */
@Serializable
data class Hole(val n: Int, val par: Int, val si: Int? = null)

@Serializable
data class Course(val name: String, val holes: List<Hole>) {
    val par: Int get() = holes.sumOf { it.par }
}

/** How a player marked a hole score on the paper card. */
@Serializable
enum class Mark { CIRCLE, DOUBLE_CIRCLE, SQUARE, DOUBLE_SQUARE }

/** What a mark means. It changes from card to card, so each card carries its own convention. */
@Serializable
enum class Relation { UNDER_PAR, BOGEY, DOUBLE_OR_WORSE, OVER_PAR }

/**
 * One scored row as read from a card. Every list is aligned with [ScoreCard.course] holes.
 * A null cell means blank or illegible. Nothing here is "corrected": the reader transcribes,
 * the validator and the reconciler decide what to trust.
 */
@Serializable
data class PlayerRow(
    val name: String,
    val strokes: List<Int?>,
    /** Other readings for each hole, best first (e.g. a 6 that could also be an 8). */
    val alternatives: List<List<Int>> = emptyList(),
    /** Reader confidence per hole, 0..1, aligned with [strokes]. Empty when the reader gives none. */
    val confidence: List<Double?> = emptyList(),
    val marks: List<Mark?> = emptyList(),
    val putts: List<Int?> = emptyList(),
    val gir: List<Boolean?> = emptyList(),
    val fairway: List<Boolean?> = emptyList(),
    /** Running total to par as printed on the card (E = 0). */
    val cumulative: List<Int?> = emptyList(),
    @SerialName("out") val front: Int? = null,
    @SerialName("in") val back: Int? = null,
    val total: Int? = null,
    val handicap: Int? = null,
    val net: Int? = null,
    val puttsFront: Int? = null,
    val puttsBack: Int? = null,
    val puttsTotal: Int? = null,
    /** Hole numbers where two independent readings of the photo disagree (set by [Consensus.merge]). */
    val disputed: List<Int> = emptyList(),
    /** Printed figures ("out", "in", "total", ...) where two readings disagree: name -> [first reading, second reading]. */
    val disputedFigures: Map<String, List<Int?>> = emptyMap(),
)

/** How readable the photo is as a whole, as the reader judged it. */
@Serializable
enum class Legibility { GOOD, FAIR, POOR }

/**
 * The reader's judgement of the photo, separate from its doubt about single digits ([PlayerRow.confidence]).
 * Recorded and passed on; [Policy] does not use it yet: whether it separates wrong rows from right ones has to be measured first.
 * [issues] are free tags (BLUR, LOW_RESOLUTION, GLARE, SHADOW, CROPPED, ANGLE, OCCLUDED) so a new one never breaks decoding.
 */
@Serializable
data class ImageQuality(val legibility: Legibility, val issues: List<String> = emptyList())

@Serializable
data class ScoreCard(
    val id: String,
    val course: Course,
    val markConvention: Map<Mark, Relation> = emptyMap(),
    val players: List<PlayerRow>,
    val notes: List<String> = emptyList(),
    /** How many independent readings of the photo this card comes from (1 = single read, 2 = merged double read). */
    val reads: Int = 1,
    /** Card-level disagreements between readings that make every row untrustworthy (different number of holes or players). */
    val disagreements: List<String> = emptyList(),
    /** Holes whose par differs between the two readings: hole number -> [first reading, second reading]. Strokes are unaffected. */
    val disputedPars: Map<Int, List<Int>> = emptyMap(),
    /** True when par and stroke index come from the app's course data ([KnownCourse.apply]) and not from the photo. */
    val parFromCourseData: Boolean = false,
    /** The reader's judgement of the photo. After [Consensus.merge]: the worse of the two readings, with the issues of both. */
    val imageQuality: ImageQuality? = null,
)

internal fun Hole.isFront() = n in 1..9
internal fun Hole.isBack() = n in 10..18
