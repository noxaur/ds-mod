package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.dragon.DragonEvent
import io.github.noxaur.dragen.api.boss.dragon.Watch
import io.github.noxaur.dragen.api.boss.dragon.on
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DragonHandlersTest {
    private val fixture = Path.of("src/test/resources/api/dragon/protector-dragon.jsonl")

    private fun play(rig: DragonRig) = rig.replay().play(fixture)

    @Test
    fun `a handler hears events until it is closed, and then stops the API watching`() {
        val openRig = DragonRig()
        var heard = 0
        openRig.api.on<DragonEvent.EyePlaced> { heard++ }
        openRig.api.on(DragonEvent.Spawned::class.java) { heard++ }.close()
        play(openRig)
        assertTrue(heard > 0, "An open handler hears the fixture's events")
        assertNotEquals(Watch.NOTHING, openRig.feed.wanted, "An open handler keeps the API watching")

        val closedRig = DragonRig()
        var missed = 0
        closedRig.api.on(DragonEvent.Spawned::class.java) { missed++ }.close()
        play(closedRig)
        assertEquals(0, missed, "A closed handler hears nothing")
        assertEquals(Watch.NOTHING, closedRig.feed.wanted, "With every handler closed, nothing watches")
    }

    @Test
    fun `a handler that closes itself while events are sent leaves the rest of the tick's events to the others`() {
        val rig = DragonRig()
        var placed = 0
        var all = 0
        lateinit var once: AutoCloseable
        once = rig.api.on<DragonEvent.EyePlaced> {
            placed++
            once.close()
        }
        rig.api.on<DragonEvent> { all++ }
        play(rig)
        assertEquals(1, placed, "A closed handler hears nothing after it closes")
        assertTrue(all > 1, "The other handler still hears every event")
    }
}
