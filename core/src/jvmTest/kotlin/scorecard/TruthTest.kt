package scorecard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TruthTest {
    private fun card(name: String) = loadCard("../truth/$name")

    @Test fun usCardIsFullyConsistent() {
        val r = CardValidator.validate(card("us-4-player.json"))
        assertEquals(emptyList(), r.findings, r.findings.joinToString("\n"))
    }

    @Test fun santanderOnlyFlagsHole7Mark() {
        val r = CardValidator.validate(card("santander.json"))
        assertEquals(0, r.errors.size, r.findings.joinToString("\n"))
        assertEquals(1, r.warnings.size, r.findings.joinToString("\n"))
        assertEquals(Code.MARK, r.warnings[0].code)
        assertEquals(7, r.warnings[0].hole)
    }

    @Test fun vintageSeparatesGoodRowsFromBadOnes() {
        val r = CardValidator.validate(card("vintage-partial.json"))
        assertTrue(r.trusted("D"), r.findings.joinToString("\n"))
        assertTrue(r.trusted("E"), r.findings.joinToString("\n"))
        assertTrue(!r.trusted("A"))
        assertTrue(!r.trusted("B"))
        assertEquals(Code.SUM_BACK, r.errors.first { it.player == "A" }.code)
        assertEquals(Code.SUM_IMPOSSIBLE, r.errors.first { it.player == "B" }.code)
    }

    @Test fun usCardCourseHandicapMatchesPrintedNet() {
        val c = card("us-4-player.json")
        c.players.forEach { assertEquals(it.total!! - it.handicap!!, it.net) }
    }
}
