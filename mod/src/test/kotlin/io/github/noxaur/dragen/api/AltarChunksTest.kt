package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.world.BlockArea
import io.github.noxaur.dragen.api.boss.dragon.DragonPhase
import io.github.noxaur.dragen.api.feed.GameFeed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class AltarChunksTest {
    private val ring = listOf(-2 to -1, -2 to 1, -1 to -2, -1 to 2, 1 to -2, 1 to 2, 2 to -1, 2 to 1)

    /** @keep Eyes go in only once the egg is whole, so an altar that is rebuilding has none. */
    private fun GameFeed.altar() {
        ring.forEach { (x, z) -> block(x, 10, z, "minecraft:end_portal_frame[eye=false,facing=north]") }
        for (y in 10..46) block(0, y, 0, "minecraft:purple_stained_glass")
    }

    @Test
    fun `an unloaded altar is forgotten and read again when its chunk returns`() {
        val rig = DragonRig()
        val feed = rig.feed
        rig.system.holdDragon()
        val fight = rig.api
        feed.tabList(listOf("Area: The End"))
        feed.altar()
        rig.tick(1)
        val seen = assertIs<DragonPhase.Respawning>(fight.phase, "an altar with its tower and no egg is rebuilding")

        feed.forget(BlockArea(-16, -64, -16, -1, 319, -1))
        rig.tick(2)
        assertEquals(null, fight.phase, "the altar's chunk unloaded, so the API no longer claims to see it")

        feed.altar()
        rig.tick(3)
        val again = assertIs<DragonPhase.Respawning>(fight.phase, "the chunk came back, so the API reads the altar again")
        assertEquals(seen.eggSpawnTick, again.eggSpawnTick, "the chunk came back, so the API reads the same altar again")
        assertEquals(seen.rebuildProgress, again.rebuildProgress, "the chunk came back, so the API reads the same altar again")
        assertEquals(seen.deathSite, again.deathSite, "the chunk came back, so the API reads the same altar again")
    }
}
