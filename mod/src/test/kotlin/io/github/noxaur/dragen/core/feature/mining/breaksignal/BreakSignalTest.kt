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
    fun `a move is safe from the end of the tick N - 2 after the last start, so 2 for a 4-tick dig and 3 for a 5-tick one`() {
        speed("3,000")
        assertEquals(4, signal.ticksToSafe(obsidian))
        dig(obsidian, 1, 0, 2, 5, 7)
        assertEquals(3, signal.ticksToSafe(obsidian))
    }

    @Test
    fun `a dig of 2 ticks or fewer is safe from the start, and a 20-tick one after 18`() {
        dig(obsidian, 1, 0, 5)
        assertEquals(1, signal.ticksToSafe(obsidian))
        dig(obsidian, 2, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, tickMillis = 95)
        assertEquals(19, signal.ticksToSafe(obsidian))
    }

    @Test
    fun `Reaction Time leads by the 10th percentile of the player's reactions once 10 are in, in whole ticks`() {
        signal.reaction.value = true
        repeat(9) { signal.reacted(140) }
        assertEquals(0, signal.lead)
        signal.reacted(700)
        assertEquals(0, signal.lead)
        signal.reacted(140)
        assertEquals(2, signal.lead)
        repeat(10) { signal.reacted(260) }
        assertEquals(2, signal.lead)
        repeat(30) { signal.reacted(260) }
        assertEquals(5, signal.lead)
        signal.reaction.value = false
        assertEquals(0, signal.lead)
    }

    @Test
    fun `nothing is predicted without Mining Speed or a dig of that block`() {
        assertNull(signal.ticksToSafe(obsidian))
        speed("3,000")
        assertNull(signal.ticksToSafe("minecraft:sandstone"))
    }

    @Test
    fun `the stages 0, 2, 5 and 7 make 4 ticks whatever Mining Speed says, and 0, 2, 4, 6 and 8 make 5`() {
        speed("1,000")
        dig(obsidian, 1, 0, 2, 5, 7)
        assertEquals(3, signal.ticksToSafe(obsidian))
        dig("minecraft:crying_obsidian", 2, 0, 2, 4, 6, 8)
        assertEquals(4, signal.ticksToSafe("minecraft:crying_obsidian"))
    }

    @Test
    fun `a block that breaks before its dig's last stage teaches nothing`() {
        dig(obsidian, 1, 0, 2)
        dig(obsidian, 2, 0, 2, 5)
        assertNull(signal.ticksToSafe(obsidian))
    }

    @Test
    fun `moving on before the break keeps both digs, and a break by someone else teaches nothing`() {
        post(BlockCracked(obsidian, 1, 0, 0, 0))
        post(BlockCracked(obsidian, 2, 0, 0, 0))
        post(BlockCracked(obsidian, 1, 0, 0, 2), BlockCracked(obsidian, 1, 0, 0, 5), BlockCracked(obsidian, 1, 0, 0, 7))
        post(BlockBroken(obsidian, 2, 0, 0, 0, Breaker.OTHER))
        assertNull(signal.ticksToSafe(obsidian))
        post(BlockBroken(obsidian, 1, 0, 0, 0, Breaker.PLAYER))
        assertEquals(3, signal.ticksToSafe(obsidian))
    }

    @Test
    fun `a tick of room is kept until 10 digs answer, then a spread of 34 ms adds none and one of 54 ms like a 290 ms server's adds one`() {
        dig(obsidian, 1, 0, 2, 5, 7)
        repeat(9) { signal.answered(150) }
        assertEquals(3, signal.ticksToSafe(obsidian))
        listOf(140L, 140, 140, 140, 145, 145, 145, 150, 150, 179).forEach { repeat(4) { _ -> signal.answered(it) } }
        assertEquals(2, signal.ticksToSafe(obsidian))
        listOf(290L, 290, 290, 290, 296, 296, 296, 300, 300, 350).forEach { repeat(4) { _ -> signal.answered(it) } }
        assertEquals(3, signal.ticksToSafe(obsidian))
    }
}
