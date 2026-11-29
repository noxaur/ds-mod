package io.github.noxaur.dragen.core.feature.mining.breaksignal

import io.github.noxaur.dragen.core.game.BlockBroken
import io.github.noxaur.dragen.core.game.BlockCracked
import io.github.noxaur.dragen.core.game.Breaker
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.core.heart.Breaks
import io.github.noxaur.dragen.harness.Harness
import io.github.noxaur.dragen.harness.text
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BreakSignalTest : Harness(alone = BreakSignal::class) {
    private val signal = tree.feature<BreakSignal>().also { it.feature.enabled = true }

    private val obsidian = "minecraft:obsidian"

    private fun speed(speed: String) = post(TabList(listOf(text("Stats:"), text(" ⸕ Mining Speed $speed"), text(""))))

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
    fun `a move is safe from the dig's second to last stage, so 5 of a 4-tick dig and 6 of a 5-tick one`() {
        speed("3,000")
        assertEquals(6, signal.safeStage(obsidian))
        dig(obsidian, 1, 0, 2, 5)
        assertEquals(5, signal.safeStage(obsidian))
    }

    @Test
    fun `a dig of 2 ticks or fewer is safe from its first crack, and a 20-tick one from stage 9`() {
        dig(obsidian, 1, 0, 5)
        assertEquals(0, signal.safeStage(obsidian))
        dig(obsidian, 2, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, tickMillis = 95)
        assertEquals(9, signal.safeStage(obsidian))
    }

    @Test
    fun `nothing is predicted without Mining Speed or a dig of that block`() {
        assertNull(signal.safeStage(obsidian))
        speed("3,000")
        assertNull(signal.safeStage("minecraft:sandstone"))
    }

    @Test
    fun `the stages 0, 2, 5 and 7 make 4 ticks whatever Mining Speed says, and 0, 2, 4 and 6 without the last make 5`() {
        speed("1,000")
        dig(obsidian, 1, 0, 2, 5, 7)
        assertEquals(5, signal.safeStage(obsidian))
        dig("minecraft:crying_obsidian", 2, 0, 2, 4, 6)
        assertEquals(6, signal.safeStage("minecraft:crying_obsidian"))
    }

    @Test
    fun `a dig with a missed stage is timed from its first crack to the break, plus the tick the capture showed it lags`() {
        dig(obsidian, 1, 0, 4, 7)
        assertEquals(5, signal.safeStage(obsidian))
    }

    @Test
    fun `moving on before the break keeps both digs, and a break by someone else teaches nothing`() {
        post(BlockCracked(obsidian, 1, 0, 0, 0))
        post(BlockCracked(obsidian, 2, 0, 0, 0))
        post(BlockCracked(obsidian, 1, 0, 0, 2), BlockCracked(obsidian, 1, 0, 0, 5))
        post(BlockBroken(obsidian, 2, 0, 0, 0, Breaker.OTHER))
        assertNull(signal.safeStage(obsidian))
        post(BlockBroken(obsidian, 1, 0, 0, 0, Breaker.PLAYER))
        assertEquals(5, signal.safeStage(obsidian))
    }
}
