package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.dragon.DragonPhase
import io.github.noxaur.dragen.api.feed.SeenEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class DragonGapTest {
    @Test
    fun `a dragon seen again after a gap does not count the gap as one tick of flight`() {
        val rig = DragonRig()
        val feed = rig.feed
        rig.system.holdDragon()
        val fight = rig.api
        feed.tabList(listOf("Area: The End"))
        fun seen(x: Double) = feed.entities(listOf(SeenEntity(7, "minecraft:ender_dragon", Vec3(x, 60.0, 0.0), 0.0, 0.0, "Dragon", emptyList())))
        for (tick in 1L..3L) {
            seen(tick - 1.0)
            rig.tick(tick)
        }
        for (tick in 4L..12L) {
            feed.entities(emptyList())
            rig.tick(tick)
        }
        seen(12.0)
        rig.tick(13)
        val dragon = (fight.phase as DragonPhase.Fighting).dragons.single()
        assertEquals(Vec3(0.0, 0.0, 0.0), dragon.velocity, "The 10 blocks it moved while unseen took ten ticks, not one")
        assertEquals(12.0, dragon.positionAt(Tick.of(14)).x, "It is not forecast to jump another 10 blocks")
    }
}
