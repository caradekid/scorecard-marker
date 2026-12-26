package scorecard

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Body of POST /v1/decide: one or two readings of the same photo and, optionally, the course as the app knows it. */
@Serializable
data class DecideRequest(val readings: List<ScoreCard>, val course: Course? = null)

@Serializable
data class DecideResponse(
    /** The card the decisions refer to: the merge of the readings, with the known course applied when one was sent. */
    val card: ScoreCard,
    val decisions: List<RowDecision>,
    val cellsCompared: Int,
    val cellsDisputed: Int,
    /** Holes where the photo's par differs from the known course: hole -> [read, known]. */
    val parDifferences: Map<Int, List<Int>> = emptyMap(),
)

@Serializable
data class ErrorResponse(val error: String)

/**
 * The decision layer over HTTP, for apps that are not written in Kotlin. It does not read photos and calls no network:
 * the caller sends the readings its own vision model produced. No authentication and no TLS: run it behind your own gateway.
 * Uses the JDK's built-in server, so there is no extra dependency.
 */
object Server {
    const val MAX_BODY_BYTES = 1_000_000
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The pure function behind POST /v1/decide. */
    fun decide(req: DecideRequest): DecideResponse {
        require(req.readings.size in 1..2) { "readings must hold one or two cards, got ${req.readings.size}" }
        var compared = 0
        var disputed = 0
        var card = req.readings[0]
        if (req.readings.size == 2) {
            val m = Consensus.merge(req.readings[0], req.readings[1])
            card = m.card; compared = m.cellsCompared; disputed = m.cellsDisputed
        }
        var diffs = emptyMap<Int, List<Int>>()
        req.course?.let { val k = KnownCourse.apply(card, it); card = k.card; diffs = k.parDifferences }
        // minReads = 2: a card read once can be at most ACCEPT_WITH_FLAG.
        return DecideResponse(card, Policy.decide(card, minReads = 2), compared, disputed, diffs)
    }

    /** JSON in, JSON out: what POST /v1/decide answers for this body. */
    fun respond(body: String): String =
        json.encodeToString(DecideResponse.serializer(), decide(json.decodeFromString(DecideRequest.serializer(), body)))

    /** Starts the server. Port 0 picks a free port: read it from the returned server's address. */
    fun start(port: Int, host: String = "127.0.0.1"): HttpServer {
        val server = HttpServer.create(InetSocketAddress(host, port), 0)
        server.createContext("/health") { ex -> if (ex.requestMethod == "GET") ex.reply(200, """{"status":"ok"}""") else ex.reply(405, error("Use GET")) }
        server.createContext("/v1/decide") { ex ->
            try {
                if (ex.requestMethod != "POST") return@createContext ex.reply(405, error("Use POST"))
                val body = ex.requestBody.readNBytes(MAX_BODY_BYTES + 1)
                if (body.size > MAX_BODY_BYTES) return@createContext ex.reply(413, error("Body larger than $MAX_BODY_BYTES bytes"))
                ex.reply(200, respond(body.decodeToString()))
            } catch (e: SerializationException) {
                ex.reply(400, error("Not a valid request: ${e.message?.lineSequence()?.firstOrNull()}"))
            } catch (e: IllegalArgumentException) {
                ex.reply(400, error(e.message ?: "Bad request"))
            } catch (e: Exception) {
                ex.reply(500, error("Internal error: ${e::class.simpleName}"))
            }
        }
        server.executor = Executors.newFixedThreadPool(4)
        server.start()
        return server
    }

    private fun error(message: String) = json.encodeToString(ErrorResponse.serializer(), ErrorResponse(message))

    private fun HttpExchange.reply(status: Int, body: String) {
        val bytes = body.encodeToByteArray()
        responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
