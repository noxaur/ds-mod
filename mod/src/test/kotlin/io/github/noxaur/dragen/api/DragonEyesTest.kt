package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.dragon.DragonPhase
import io.github.noxaur.dragen.api.boss.dragon.EyeEvent
import io.github.noxaur.dragen.api.boss.dragon.EyeKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DragonEyesTest {
    private val rig = DragonRig()
    private val placed = ArrayList<EyeEvent>()
    private val removed = ArrayList<EyeEvent>()
    private val fight = rig.api.watch()
    private var gameTime = 0L

    init {
        rig.api.events.onEyePlaced { placed += it }
        rig.api.events.onEyeRemoved { removed += it }
        rig.feed.self(SELF)
        RING.forEach { (x, z) -> frame(x, z, eye = false) }
        repeat(TOWER) { rig.feed.block(CENTER, Y + it, CENTER, "minecraft:glass") }
        var egg = 0
        for (y in Y + TOWER until Y + TOWER + 34) for (x in CENTER - 7..CENTER + 7) for (z in CENTER - 7..CENTER + 7) {
            if (egg++ < EGG) rig.feed.block(x, y, z, "minecraft:obsidian")
        }
        tick()
    }

    private fun frame(x: Int, z: Int, eye: Boolean) = rig.feed.block(x, Y, z, "minecraft:end_portal_frame[eye=$eye,facing=north]")

    private fun chat(name: String, count: Int, eye: String = "Summoning Eye") = rig.feed.chat("» $name placed a $eye! ($count/8)")

    private fun tick() = rig.tick(++gameTime)

    private fun summoning() = assertIs<DragonPhase.Summoning>(fight.phase.orNull())

    @Test
    fun `an eye the player places names them by their own name and as themselves`() {
        frame(RING[0].first, RING[0].second, eye = true)
        chat("You", 1)
        tick()
        val eye = placed.single().eye
        assertEquals(SELF to true, eye.placer.orNull()?.let { it.name to it.self })
        assertEquals(EyeKind.SummoningEye, eye.kind.orNull())
        assertEquals(listOf(eye.placer), summoning().eyes.map { it.placer }, "The phase lists the eye with its placer")
    }

    @Test
    fun `an eye another player places names them, and taking it back keeps the name`() {
        chat(OTHER, 1, "Golden Eye")
        frame(RING[1].first, RING[1].second, eye = true)
        tick()
        assertEquals(OTHER to false, placed.single().eye.placer.orNull()?.let { it.name to it.self })
        assertEquals(EyeKind.GoldenEye, placed.single().eye.kind.orNull())
        frame(RING[1].first, RING[1].second, eye = false)
        tick()
        assertEquals(OTHER, removed.single().eye.placer.orNull()?.name, "Taking an eye back keeps who placed it")
        assertEquals(emptyList(), summoning().eyes)
    }

    @Test
    fun `a line in the server's colour codes reads the same`() {
        frame(RING[4].first, RING[4].second, eye = true)
        rig.feed.chat("§5» §dYou placed a §6Golden Eye§d! §7(§e1§7/§a8§7)")
        tick()
        assertEquals(EyeKind.GoldenEye, placed.single().eye.kind.orNull())
        assertEquals(SELF, placed.single().eye.placer.orNull()?.name)
    }

    @Test
    fun `an eye with no constant arrives by its chat name`() {
        frame(RING[5].first, RING[5].second, eye = true)
        chat(OTHER, 1, "Ender Eye")
        tick()
        assertEquals("Ender Eye", placed.single().eye.kind.orNull()?.name)
    }

    @Test
    fun `two eyes placed on one tick have no known placer, since which frame is whose can't be told`() {
        frame(RING[2].first, RING[2].second, eye = true)
        frame(RING[3].first, RING[3].second, eye = true)
        chat("You", 1)
        chat(OTHER, 2)
        tick()
        assertEquals(listOf<Known<Player>>(Known.Unknown, Known.Unknown), placed.map { it.eye.placer })
        assertEquals(2, summoning().eyes.size)
    }

    @Test
    fun `taking back every eye from a part-filled altar is no summon, and each removal is told`() {
        val summoned = ArrayList<Any>()
        rig.api.events.onSummoned { summoned += it }
        frame(RING[0].first, RING[0].second, eye = true)
        tick()
        frame(RING[1].first, RING[1].second, eye = true)
        tick()
        frame(RING[0].first, RING[0].second, eye = false)
        frame(RING[1].first, RING[1].second, eye = false)
        tick()
        assertEquals(emptyList(), summoned)
        assertEquals(2, removed.size)
        summoning()
    }

    @Test
    fun `an eye swapped for another on one tick keeps each eye's own placer and kind`() {
        chat(OTHER, 1)
        frame(RING[0].first, RING[0].second, eye = true)
        tick()
        frame(RING[0].first, RING[0].second, eye = false)
        frame(RING[0].first, RING[0].second, eye = true)
        chat("You", 1, "Golden Eye")
        tick()
        assertEquals(OTHER to EyeKind.SummoningEye, removed.single().eye.let { it.placer.orNull()?.name to it.kind.orNull() })
        assertEquals(SELF to EyeKind.GoldenEye, summoning().eyes.single().let { it.placer.orNull()?.name to it.kind.orNull() })
    }

    @Test
    fun `an eye taken while nothing watched is not told when the watch reopens`() {
        val quiet = DragonRig()
        val gone = ArrayList<EyeEvent>()
        val fight = quiet.api.watch()
        quiet.feed.wanted
        fun frames(taken: Boolean) = RING.forEachIndexed { i, (x, z) -> quiet.feed.block(x, Y, z, "minecraft:end_portal_frame[eye=${i == 0 && !taken}]") }
        frames(taken = false)
        quiet.tick(1)
        fight.close()
        quiet.feed.wanted
        quiet.tick(2)
        quiet.api.watch()
        quiet.api.events.onEyeRemoved { gone += it }
        quiet.feed.wanted
        frames(taken = true)
        quiet.tick(3)
        assertEquals(emptyList(), gone)
    }

    private companion object {
        const val SELF = "Alex"
        const val OTHER = "Steve"
        const val Y = 10
        const val CENTER = 2
        const val TOWER = 38
        const val EGG = 2_002
        val RING = listOf(0 to 1, 0 to 3, 4 to 1, 4 to 3, 1 to 0, 3 to 0, 1 to 4, 3 to 4)
    }
}
