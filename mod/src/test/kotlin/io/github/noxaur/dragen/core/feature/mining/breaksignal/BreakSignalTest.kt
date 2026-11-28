package io.github.noxaur.dragen.core.feature.mining.breaksignal

import io.github.noxaur.dragen.core.game.ServerTime
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.core.heart.Breaks
import io.github.noxaur.dragen.harness.Harness
import io.github.noxaur.dragen.harness.text
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BreakSignalTest : Harness(alone = BreakSignal::class) {
    private val signal = tree.feature<BreakSignal>().also { it.feature.enabled = true }

    private fun speed(speed: String) = post(TabList(listOf(text("Stats:"), text(" ⸕ Mining Speed $speed"), text(""))))

    private fun clock(seconds: Int, ticks: Long) {
        for (i in 0..seconds) {
            if (i > 0) time += 1_000
            post(ServerTime(i * ticks))
        }
    }

    @Test
    fun `a dig takes strength times 30 over Mining Speed in ticks, at least 4, and none at the instant threshold`() {
        assertEquals(5, Breaks.serverTicks(500, 3_000.0))
        assertEquals(4, Breaks.serverTicks(30, 300.0))
        assertEquals(0, Breaks.serverTicks(500, 15_000.0))
        assertEquals(4, Breaks.serverTicks(500, 15_000.0, ore = true))
        assertEquals(200, Breaks.serverTicks(500, 0.0))
    }

    @Test
    fun `the server breaks Obsidian five ticks after the dig starts at 3,000 Mining Speed, plus the offset`() {
        speed("3,000")
        assertEquals(10_000L + 250 + 50, signal.brokenAt("minecraft:obsidian", 10_000))
        signal.offset.value = 0f
        assertEquals(10_250L, signal.brokenAt("minecraft:obsidian", 10_000))
    }

    @Test
    fun `a server at 10 TPS takes twice as long`() {
        speed("3,000")
        signal.offset.value = 0f
        clock(3, 10)
        assertEquals(10_500L, signal.brokenAt("minecraft:obsidian", 10_000))
    }

    @Test
    fun `nothing is predicted without Mining Speed or for a block with no known strength`() {
        assertNull(signal.brokenAt("minecraft:obsidian", 10_000))
        speed("3,000")
        assertNull(signal.brokenAt("minecraft:sandstone", 10_000))
    }
}
