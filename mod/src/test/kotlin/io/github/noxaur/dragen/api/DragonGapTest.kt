package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.dragon.Cycle
import io.github.noxaur.dragen.api.boss.dragon.SeenEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class DragonGapTest {
    @Test
    fun `a dragon seen again after a gap does not count the gap as one tick of flight`() {
        val rig = DragonRig()
        val feed = rig.system.feed
        rig.system.api.watch()
        feed.tabList(listOf("Area: The End"))
        fun seen(x: Double) = feed.entities(listOf(SeenEntity(7, "minecraft:ender_dragon", Vec(x, 60.0, 0.0), 0.0, 0.0, "Dragon", emptyList())))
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
        val dragon = (rig.system.api.cycle as Cycle.Fighting).dragons.single()
        assertEquals(Vec.ZERO, dragon.body.velocity, "The 10 blocks it moved while unseen took ten ticks, not one")
        assertEquals(12.0, dragon.predict(Ticks(1.0)).x, "It is not forecast to jump another 10 blocks")
    }
}
