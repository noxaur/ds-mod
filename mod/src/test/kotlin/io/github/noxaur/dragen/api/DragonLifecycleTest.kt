package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.dragon.AttackEnded
import io.github.noxaur.dragen.api.dragon.AttackStarted
import io.github.noxaur.dragen.api.dragon.ProjectileGone
import io.github.noxaur.dragen.api.dragon.StepReached
import io.github.noxaur.dragen.api.dragon.AttackStep
import io.github.noxaur.dragen.api.dragon.DragonPhase
import io.github.noxaur.dragen.api.feed.SeenEntity
import io.github.noxaur.dragen.api.feed.Watch
import io.github.noxaur.dragen.api.world.Zone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class DragonLifecycleTest {
    private val rig = DragonRig()
    private val feed = rig.feed
    private val started = ArrayList<AttackStarted>()
    private val ended = ArrayList<AttackEnded>()

    init {
        rig.api.on<AttackStarted> { started += it }
        rig.api.on<AttackEnded> { ended += it }
        feed.tabList(listOf("Area: The End"))
    }

    private fun seen(id: Int, type: String, x: Double) = SeenEntity(id, "minecraft:$type", Vec3(x, 60.0, 0.0), 0.0, 0.0, type, emptyList())

    private fun dragon(id: Int = 7) = seen(id, "ender_dragon", 0.0)

    private fun fireball(x: Double) = seen(99, "fireball", x)

    private fun spawned() {
        feed.chat("☠ The Protector Dragon has spawned!")
        tick(1, dragon())
    }

    private fun tick(tick: Long, vararg seen: SeenEntity) {
        feed.entities(seen.toList())
        rig.tick(tick)
    }

    @Test
    fun `a dragon that de-spawns mid-attack ends the attack`() {
        val held = rig.system.holdDragon()
        spawned()
        feed.chat("[BOSS] Protector Dragon: You will never catch me!")
        tick(2, dragon())
        feed.chat("☠ The Protector Dragon has de-spawned.")
        tick(3, dragon())
        assertEquals(started.map { it.attack.id }, ended.map { it.attack.id })
        held.close()
    }

    @Test
    fun `a fireball that outlives its dragon is still told gone`() {
        val gone = ArrayList<ProjectileGone>()
        rig.api.on<ProjectileGone> { gone += it }
        rig.system.holdDragon()
        spawned()
        feed.chat("[BOSS] Protector Dragon: FIREBALL!!")
        tick(2, dragon(), fireball(1.0))
        tick(3, dragon(), fireball(2.0))
        feed.chat("☠ The Protector Dragon has de-spawned.")
        tick(4, dragon(), fireball(3.0))
        tick(5, fireball(4.0))
        tick(6)
        assertEquals(1, gone.size)
    }

    @Test
    fun `a clock set back a tick reaches no step twice`() {
        val reached = ArrayList<StepReached>()
        rig.api.on<StepReached> { reached += it }
        rig.system.holdDragon()
        tick(1, dragon())
        feed.chat("[BOSS] Protector Dragon: I call upon the god of thunder")
        tick(1, dragon())
        for (at in listOf(21L, 22L, 21L, 22L)) tick(at, dragon())
        assertEquals(listOf(0), reached.map { it.step.index })
    }

    @Test
    fun `a reader cannot change a list the API hands out`() {
        rig.system.holdDragon()
        tick(1, dragon())
        feed.chat("[BOSS] Protector Dragon: I call upon the god of thunder")
        tick(2, dragon())
        val steps = started.single().attack.steps as MutableList<AttackStep>
        assertFailsWith<UnsupportedOperationException> { steps.clear() }
        val zones = rig.system.api.world.zones as MutableList<Zone>
        assertFailsWith<UnsupportedOperationException> { zones.removeAt(0) }
    }

    @Test
    fun `the last fight's spawn line does not name the next dragon`() {
        rig.system.holdDragon()
        val fight = rig.api
        spawned()
        feed.chat("☠ The Protector Dragon has de-spawned.")
        tick(2, dragon())
        tick(3)
        feed.tabList(listOf("Area: The End", "Dragons:", "Strong Dragon 100❤"))
        tick(4, dragon(id = 8))
        val type = (fight.phase as DragonPhase.Fighting).dragons.single().type
        assertEquals("Strong", type?.name)
    }

    @Test
    fun `a dragon that left while nothing watched is not fought on the next watch`() {
        val quiet = DragonRig()
        quiet.feed.tabList(listOf("Area: The End"))
        val held = quiet.system.holdDragon()
        quiet.feed.wanted
        quiet.feed.entities(listOf(dragon()))
        quiet.tick(1)
        held.close()
        quiet.feed.wanted
        for (at in 2L..99L) quiet.tick(at)
        quiet.system.holdDragon()
        val again = quiet.api
        quiet.feed.wanted
        quiet.feed.entities(emptyList())
        quiet.tick(100)
        assertNotEquals<Any?>(DragonPhase.Fighting::class, again.phase?.let { it::class })
    }

    @Test
    fun `a read keeps the scan when the server sets its clock back a few ticks`() {
        val rig = DragonRig()
        rig.tick(1_200)
        rig.api.phase
        rig.tick(1_195)
        assertNotEquals(Watch.NOTHING, rig.feed.wanted)
    }

    @Test
    fun `a read before a warp to a world whose clock is earlier stops the scan`() {
        val quiet = DragonRig()
        quiet.tick(30_000)
        quiet.api.phase
        assertNotEquals(Watch.NOTHING, quiet.feed.wanted)
        quiet.feed.worldChanged()
        quiet.tick(100)
        assertEquals(Watch.NOTHING, quiet.feed.wanted)
        quiet.tick(30_001)
        assertEquals(Watch.NOTHING, quiet.feed.wanted, "a read from the world before the warp does not count once the new world's clock reaches it")
    }
}
