package io.github.noxaur.dragen.core.feature.end.trackers.zealottracker

import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.harness.Harness
import io.github.noxaur.dragen.harness.chat
import io.github.noxaur.dragen.harness.lines
import io.github.noxaur.dragen.harness.readCapture
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ZealotTrackerTest : Harness(alone = ZealotTracker::class) {
    private val firstZealotKill = readCapture(Path.of("src/test/resources/features/zealot-tracker/kills.jsonl")).filter { it.time == 1794683674459 }.map { it.event }

    init {
        post(TabList(lines("Area: The End")))
    }

    @Test
    fun `the tracker shows from the first zealot kill until the tick a minute after the last`() {
        assertNull(hud(), "standing in The End is not grinding zealots")
        post(*firstZealotKill.toTypedArray())
        assertNotNull(hud())
        val killed = time
        pass(59_900)
        assertNotNull(hud())
        pass(killed + 60_000 - time)
        assertNull(hud(), "the readout closes on the tick the activity ends, not on its next refresh")
    }

    private fun rate() = hud()?.rows?.map { it.text.plain }?.single { it.startsWith("Eyes per Hour") }

    @Test
    fun `eyes per hour counts only the time the tracker showed`() {
        post(*firstZealotKill.toTypedArray())
        post(chat("RARE DROP! (Summoning Eye) (✯ 180%)"))
        pass(60_000)
        assertNull(hud())
        pass(10 * 60_000)
        post(*firstZealotKill.toTypedArray())
        pass(1)
        assertEquals("Eyes per Hour: 60.0", rate())
    }
}
