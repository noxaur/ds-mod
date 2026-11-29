package io.github.noxaur.dragen.core.feature.mining.breaksignal

import io.github.noxaur.dragen.core.game.BlockBroken
import io.github.noxaur.dragen.core.game.BlockCracked
import io.github.noxaur.dragen.core.game.Breaker
import io.github.noxaur.dragen.core.game.ServerTime
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.core.heart.Breaks
import io.github.noxaur.dragen.harness.Harness
import io.github.noxaur.dragen.harness.text
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BreakSignalTest : Harness(alone = BreakSignal::class) {
    private val signal = tree.feature<BreakSignal>().also { it.feature.enabled = true }

    private val obsidian = "minecraft:obsidian"

    @BeforeTest
    fun noOffset() {
        signal.offset.value = 0f
    }

    private fun speed(speed: String) = post(TabList(listOf(text("Stats:"), text(" ⸕ Mining Speed $speed"), text(""))))

    private fun clock(seconds: Int, ticks: Long) {
        for (i in 0..seconds) {
            if (i > 0) time += 1_000
            post(ServerTime(i * ticks))
        }
    }

    private fun dig(block: String, x: Int, vararg stages: Int, tickMillis: Long = 50) {
        for (stage in stages) {
            post(BlockCracked(block, x, 0, 0, stage))
            time += tickMillis
        }
        post(BlockBroken(block, x, 0, 0, 0, Breaker.PLAYER))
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
    fun `with no dig seen yet, the server breaks Obsidian five ticks after the start at 3,000 Mining Speed, plus the offset`() {
        speed("3,000")
        assertEquals(10_250L, signal.brokenAt(obsidian, 10_000))
        signal.offset.value = 50f
        assertEquals(10_300L, signal.brokenAt(obsidian, 10_000))
    }

    @Test
    fun `a server at 10 TPS takes twice as long`() {
        speed("3,000")
        clock(3, 10)
        assertEquals(10_500L, signal.brokenAt(obsidian, 10_000))
    }

    @Test
    fun `nothing is predicted without Mining Speed or a dig of that block`() {
        assertNull(signal.brokenAt(obsidian, 10_000))
        speed("3,000")
        assertNull(signal.brokenAt("minecraft:sandstone", 10_000))
    }

    @Test
    fun `the stages 0, 2, 5 and 7 of a capture's dig make it 4 ticks, whatever Mining Speed says`() {
        speed("1,000")
        dig(obsidian, 1, 0, 2, 5, 7)
        assertEquals(10_200L, signal.brokenAt(obsidian, 10_000))
    }

    @Test
    fun `a block dug without its Mining Speed known is learned from its stages`() {
        dig("minecraft:sandstone", 1, 0, 2, 4, 6, 8)
        assertEquals(10_250L, signal.brokenAt("minecraft:sandstone", 10_000))
    }

    @Test
    fun `a dig with a missed stage or more than 10 ticks is timed from its first crack to the break, plus the tick the capture showed it lags`() {
        dig(obsidian, 1, 0, 5, 7, tickMillis = 50)
        assertEquals(10_200L, signal.brokenAt(obsidian, 10_000))
        dig(obsidian, 2, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, tickMillis = 95)
        assertEquals(11_000L, signal.brokenAt(obsidian, 10_000))
    }

    @Test
    fun `moving on before the break keeps both digs, and a break by someone else teaches nothing`() {
        post(BlockCracked(obsidian, 1, 0, 0, 0))
        post(BlockCracked(obsidian, 2, 0, 0, 0))
        post(BlockCracked(obsidian, 1, 0, 0, 2), BlockCracked(obsidian, 1, 0, 0, 5), BlockCracked(obsidian, 1, 0, 0, 7))
        post(BlockBroken(obsidian, 2, 0, 0, 0, Breaker.OTHER))
        assertNull(signal.brokenAt(obsidian, 10_000))
        post(BlockBroken(obsidian, 1, 0, 0, 0, Breaker.PLAYER))
        assertEquals(10_200L, signal.brokenAt(obsidian, 10_000))
    }
}
