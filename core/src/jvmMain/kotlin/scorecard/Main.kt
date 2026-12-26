package scorecard

import java.io.File
import kotlin.random.Random
import kotlin.system.exitProcess
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val json = Json { ignoreUnknownKeys = true }
private val pretty = Json { prettyPrint = true; encodeDefaults = true }

fun loadCard(path: String): ScoreCard = json.decodeFromString(ScoreCard.serializer(), File(path).readText())

private const val USAGE = """usage:
  cli validate  <card.json>
  cli reconcile <card.json>
  cli merge     <read1.json> <read2.json>   two independent readings of one photo -> one card (JSON on stdout)
  cli decide    <card.json> [--single-read-ok]   JSON: per player ACCEPT / ACCEPT_WITH_FLAG / ASK with questions
                                          (a card read once can be at most ACCEPT_WITH_FLAG unless --single-read-ok)
  cli course    <card.json> <course.json>   par and stroke index from known course data instead of the photo (JSON on stdout)
  cli request   <request.json>          the body of POST /v1/decide from a file, same JSON answer on stdout
  cli serve     <port>                  the decision layer over HTTP on 127.0.0.1 (SCORECARD_HOST to change): POST /v1/decide, GET /health
  cli simulate  <card.json> [...]      silent-error rate of the checks under simulated misreads"""

fun main(args: Array<String>) {
    if (args.size < 2 || args[0] !in setOf("validate", "reconcile", "decide", "simulate", "merge", "course", "serve", "request")) {
        System.err.println(USAGE)
        exitProcess(2)
    }
    if (args[0] == "simulate") return simulate(args.drop(1))
    if (args[0] == "request") {
        try {
            println(Server.respond(File(args[1]).readText()))
        } catch (e: IllegalArgumentException) {   // SerializationException is one too
            System.err.println("Not a valid request: ${e.message?.lineSequence()?.firstOrNull()}")
            exitProcess(1)
        }
        return
    }
    if (args[0] == "serve") {
        val port = args[1].toIntOrNull() ?: run { System.err.println(USAGE); exitProcess(2) }
        val server = Server.start(port, System.getenv("SCORECARD_HOST") ?: "127.0.0.1")
        System.err.println("scorecard service on http://${server.address.hostString}:${server.address.port} (POST /v1/decide, GET /health). No authentication: keep it behind your own gateway.")
        return
    }
    if (args[0] == "merge") {
        if (args.size != 3) { System.err.println(USAGE); exitProcess(2) }
        val r = Consensus.merge(loadCard(args[1]), loadCard(args[2]))
        System.err.println("double read: ${r.cellsCompared} stroke cells compared, ${r.cellsDisputed} disputed" +
            r.card.players.filter { it.disputed.isNotEmpty() }.joinToString("") { " [${it.name}: holes ${it.disputed.joinToString()}]" } +
            r.card.disagreements.joinToString("") { " [CARD: $it]" })
        println(pretty.encodeToString(ScoreCard.serializer(), r.card))
        return
    }
    if (args[0] == "course") {
        if (args.size != 3) { System.err.println(USAGE); exitProcess(2) }
        val r = KnownCourse.apply(loadCard(args[1]), json.decodeFromString(Course.serializer(), File(args[2]).readText()))
        System.err.println("known course: par differed from the photo on ${r.parDifferences.size} hole(s)" +
            r.parDifferences.entries.joinToString("") { (h, v) -> " [hole $h: read ${v[0]}, course ${v[1]}]" } +
            r.card.disagreements.joinToString("") { " [CARD: $it]" })
        println(pretty.encodeToString(ScoreCard.serializer(), r.card))
        return
    }
    val card = loadCard(args[1])
    when (args[0]) {
        "validate" -> {
            val r = CardValidator.validate(card)
            println("${card.id}: ${r.errors.size} errors, ${r.warnings.size} warnings")
            r.findings.forEach { println("  [${it.severity}] ${it.player} hole=${it.hole ?: "-"} ${it.code}: ${it.message}") }
            card.players.forEach { println("  ${it.name}: ${if (r.trusted(it.name)) "trusted" else "needs review"}") }
        }
        "reconcile" -> card.players.forEach { p ->
            Reconciler.reconcile(card, p).forEach { s ->
                println("${p.name} ${s.label}: ${s.status} ${s.strokes}" + if (s.candidates.isNotEmpty()) "  candidates=${s.candidates}" else "")
            }
        }
        "decide" -> println(pretty.encodeToString(ListSerializer(RowDecision.serializer()),
            Policy.decide(card, minReads = if ("--single-read-ok" in args) 1 else 2)))
    }
}

private fun simulate(files: List<String>) {
    val rng = Random(42)
    val rows = files.map(::loadCard).flatMap { c ->
        val report = CardValidator.validate(c)
        c.players.filter { report.trusted(it.name) && it.strokes.none { s -> s == null } }.map { c to it }
    }
    println("rows used: ${rows.size} (only rows whose own printed figures are consistent), 2000 trials each")
    println("%-8s %-10s %-9s %-9s %-9s %-11s %-9s".format("misread", "knows doubt", "silent", "flagged", "asked", "false alarm", "accepted"))
    simulateTable(rows, rng)
    println()
    println("two readings merged (minReads = 2); 'repeat' = chance the second reading repeats the first one's misread on the same cell")
    println("%-8s %-8s %-9s %-9s %-9s %-11s %-9s".format("misread", "repeat", "silent", "flagged", "asked", "false alarm", "accepted"))
    for (p in listOf(0.01, 0.03, 0.05, 0.10)) for (r in listOf(0.0, 0.5, 0.9)) {
        val s = rows.map { (c, row) -> Simulation.run(c, row, p, 0.0, 2000, rng, reads = 2, repeatRate = r) }.reduce { a, b -> a + b }
        fun pct(a: Int, b: Int) = if (b == 0) "n/a" else "%.2f%%".format(100.0 * a / b)
        println("%-8s %-8s %-9s %-9s %-9s %-11s %-9s".format(
            "%.0f%%".format(p * 100), "%.0f%%".format(r * 100),
            pct(s.silent, s.wrongRows), pct(s.flagged, s.wrongRows), pct(s.wrongRows - s.silent - s.flagged, s.wrongRows),
            pct(s.falseAlarms, s.cleanRows), pct(s.accepted, s.rows),
        ))
    }
}

private fun simulateTable(rows: List<Pair<ScoreCard, PlayerRow>>, rng: Random) {
    for (p in listOf(0.01, 0.03, 0.05, 0.10)) for (q in listOf(0.0, 0.5)) {
        val s = rows.map { (c, r) -> Simulation.run(c, r, p, q, 2000, rng) }.reduce { a, b -> a + b }
        fun pct(a: Int, b: Int) = if (b == 0) "n/a" else "%.2f%%".format(100.0 * a / b)
        println("%-8s %-10s %-9s %-9s %-9s %-11s %-9s".format(
            "%.0f%%".format(p * 100), "%.0f%%".format(q * 100),
            pct(s.silent, s.wrongRows), pct(s.flagged, s.wrongRows), pct(s.wrongRows - s.silent - s.flagged, s.wrongRows),
            pct(s.falseAlarms, s.cleanRows), pct(s.accepted, s.rows),
        ))
    }
}
