package io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoomTest {
    private val open = Room.of(List(24) { null }, walls = 0)

    @Test
    fun `open air has no echo and keeps the line clear`() {
        assertEquals(0f, open.echo)
        assertEquals(1f, open.clarity)
        assertEquals(1f, open.level)
    }

    @Test
    fun `a closed hall rings longer and echoes louder than a small room`() {
        val hall = Room.of(List(24) { 30.0 }, walls = 0)
        val small = Room.of(List(24) { 3.0 }, walls = 0)
        assertTrue(hall.decaySeconds > small.decaySeconds && small.decaySeconds > open.decaySeconds, "hall ${hall.decaySeconds}, small ${small.decaySeconds}, open ${open.decaySeconds}")
        assertTrue(hall.reverb > open.reverb)
        assertTrue(hall.delaySeconds > small.delaySeconds)
    }

    @Test
    fun `the nearest surface sets the first echo, and the farthest how far the echoes spread`() {
        val canyon = Room.of(listOf(17.15, 34.3, null), walls = 0)
        assertEquals(0.1f, canyon.echoSeconds, 0.001f)
        assertEquals(0.1f, canyon.echoSpreadSeconds, 0.001f)
        assertTrue(canyon.echo > 0f)
    }

    @Test
    fun `even open air gives a dragon's voice a long tail`() {
        assertTrue(open.decaySeconds >= 1.5f && open.reverb > 0f, "$open")
    }

    @Test
    fun `each wall between speaker and listener takes treble first, and past five walls nothing more`() {
        val one = Room.of(emptyList(), walls = 1)
        val three = Room.of(emptyList(), walls = 3)
        assertTrue(one.clarity < 1f && three.clarity < one.clarity)
        assertTrue(three.level < one.level && one.clarity < one.level)
        assertEquals(Room.of(emptyList(), walls = 5), Room.of(emptyList(), walls = 40))
    }
}
