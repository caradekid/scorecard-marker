package scorecard

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class ServerTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val cardJson = File("../truth/us-4-player.json").readText()
    private val base = loadCard("../truth/us-4-player.json")
    private lateinit var server: com.sun.net.httpserver.HttpServer
    private val client = HttpClient.newHttpClient()

    @BeforeTest fun start() { server = Server.start(0) }
    @AfterTest fun stop() { server.stop(0) }

    private fun url(path: String) = URI("http://127.0.0.1:${server.address.port}$path")
    private fun post(body: String): HttpResponse<String> =
        client.send(HttpRequest.newBuilder(url("/v1/decide")).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
    private fun decisions(r: HttpResponse<String>) = json.decodeFromString(DecideResponse.serializer(), r.body())

    @Test fun health() {
        val r = client.send(HttpRequest.newBuilder(url("/health")).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, r.statusCode())
        assertEquals("""{"status":"ok"}""", r.body())
    }

    @Test fun twoAgreeingReadingsAreAccepted() {
        val r = post("""{"readings":[$cardJson,$cardJson]}""")
        assertEquals(200, r.statusCode(), r.body())
        val d = decisions(r)
        assertEquals(72, d.cellsCompared)
        assertEquals(0, d.cellsDisputed)
        assertTrue(d.decisions.all { it.decision == Decision.ACCEPT }, r.body())
    }

    @Test fun aCellTheReadingsDisagreeOnIsAskedWithItsCode() {
        val other = Json.encodeToString(ScoreCard.serializer(), base.copy(players = base.players.mapIndexed { i, p ->
            if (i == 0) p.copy(strokes = p.strokes.toMutableList().also { it[0] = it[0]!! + 1 }) else p }))
        val d = decisions(post("""{"readings":[$cardJson,$other]}"""))
        assertEquals(1, d.cellsDisputed)
        assertEquals(Decision.ASK, d.decisions[0].decision)
        assertEquals(QuestionCode.READINGS_DISAGREE_CELL, d.decisions[0].questions.single().code)
        assertTrue(d.decisions.drop(1).all { it.decision == Decision.ACCEPT })
    }

    @Test fun oneReadingIsNeverPlainAccept() {
        val d = decisions(post("""{"readings":[$cardJson]}"""))
        assertTrue(d.decisions.all { it.decision == Decision.ACCEPT_WITH_FLAG && NoteCode.READ_ONCE in it.noteCodes })
    }

    @Test fun aKnownCourseReplacesThePar() {
        val course = Json.encodeToString(Course.serializer(), base.course.copy(holes = base.course.holes.map { if (it.n == 1) it.copy(par = it.par + 1) else it }))
        val d = decisions(post("""{"readings":[$cardJson,$cardJson],"course":$course}"""))
        assertEquals(listOf(1), d.parDifferences.keys.toList())
        assertTrue(d.card.parFromCourseData)
    }

    @Test fun badRequestsGetAClearError() {
        assertEquals(400, post("not json").statusCode())
        assertEquals(400, post("""{"readings":[]}""").statusCode())
        assertEquals(400, post("""{"readings":[$cardJson,$cardJson,$cardJson]}""").statusCode())
        assertEquals(413, post("\"" + "x".repeat(Server.MAX_BODY_BYTES + 10) + "\"").statusCode())
        val get = client.send(HttpRequest.newBuilder(url("/v1/decide")).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(405, get.statusCode())
    }
}
