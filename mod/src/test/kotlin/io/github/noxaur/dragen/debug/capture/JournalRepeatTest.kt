package io.github.noxaur.dragen.debug.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JournalRepeatTest {
    private fun line(t: Long, tick: Int, type: String, data: String = "{}") = """{"t":$t,"tick":$tick,"type":"feed.$type","data":$data}"""

    private fun quiet(tick: Int, t: Long = 1000) = listOf(
        line(t, tick, "clock.tick", """{"gameTime":${tick + 100}}"""),
        line(t, tick, "entities", """{"seen":[]}"""),
        line(t, tick, "tick"),
    )

    @Test
    fun `a run of ticks that differ only by one tick and one game time is one record, and expands back to every line`() {
        val lines = listOf(line(0, 0, "journal", """{"format":1,"fedBefore":false}""")) + (0..99).flatMap { quiet(it) } +
            """{"t":1000,"tick":100,"type":"system","data":{}}""" + quiet(100) + quiet(101, t = 1050) + quiet(102, t = 1100)
        val compact = compactJournal(lines)

        assertEquals(1 + 3 + 3 + 1 + 1 + 3 + 3 + 3, compact.size, "The marker makes tick 0 unlike tick 1, so ticks 2 to 99 repeat tick 1:\n" + compact.joinToString("\n"))
        assertEquals(1, compact.count { "\"feed.repeat\"" in it && "\"ticks\":98" in it })
        assertEquals(lines, expandJournal(compact.asSequence()).toList())
    }

    @Test
    fun `a repeat with no whole tick before it, inside a tick, or of the wrong shape fails`() {
        val marker = line(0, 0, "journal", """{"format":1,"fedBefore":false}""")
        val repeat = line(0, 0, "repeat", """{"ticks":2}""")
        for (lines in listOf(
            listOf(marker, repeat),
            listOf(marker) + quiet(0) + line(1000, 1, "clock.tick", """{"gameTime":101}""") + repeat,
            listOf(marker) + quiet(0) + line(0, 0, "repeat", """{"ticks":"two"}"""),
        )) {
            assertFailsWith<IllegalStateException>(lines.joinToString("\n")) { expandJournal(lines.asSequence()).toList() }
        }
    }
}
