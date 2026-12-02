package io.github.noxaur.dragen.core.feature

import io.github.noxaur.dragen.api.feed.SeenEntity
import io.github.noxaur.dragen.api.dragon.DragonSpawned
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.harness.Harness
import io.github.noxaur.dragen.harness.chat
import io.github.noxaur.dragen.harness.text
import io.github.noxaur.dragen.core.config.SettingsTree
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.combat.bosses.bossbeacon.BossBeacon
import io.github.noxaur.dragen.core.feature.combat.bosses.bosstracer.BossTracer
import io.github.noxaur.dragen.core.feature.end.dragon.dragontimer.DragonTimer
import io.github.noxaur.dragen.core.feature.end.dragon.eyeguard.EyeGuard
import io.github.noxaur.dragen.core.feature.end.dragon.fireballalert.FireballAlert
import io.github.noxaur.dragen.core.feature.end.protector.protectorstatus.ProtectorStatus
import io.github.noxaur.dragen.core.feature.hud.equipmentdisplay.EquipmentDisplay
import io.github.noxaur.dragen.core.feature.general.dragen.dragsimonly.DragSimOnly
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.Boss
import io.github.noxaur.dragen.core.game.ContainerOpened
import io.github.noxaur.dragen.core.game.EntityGone
import io.github.noxaur.dragen.core.game.EntitySeen
import io.github.noxaur.dragen.core.game.LeftServer
import io.github.noxaur.dragen.core.game.Sidebar
import io.github.noxaur.dragen.core.game.SystemMessage
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.core.game.WorldChanged
import io.github.noxaur.dragen.core.text.Role
import io.github.noxaur.dragen.core.text.text as styled
import io.github.noxaur.dragen.core.hud.HudBlock
import io.github.noxaur.dragen.core.world.EntityBeam
import io.github.noxaur.dragen.core.world.Tracer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class GameTest : Harness() {
    private val config = tree.config

    private inner class SidebarListener {
        var heard = 0
        val feature = Feature(config, "listener", Area.ANYWHERE, Store.END, "Hears the sidebar in a test.").apply {
            on<Sidebar> { _, _ -> heard++ }
        }
    }

    private inner class SpawnListener {
        val feature = Feature(config, "spawn-listener", Area.END, Store.END, "Hears a dragon spawn in a test.")
        var spawned by feature.world { false }

        init {
            feature.line("☠ The Young Dragon has spawned!") { spawned = true }
        }

        val game = Game(listOf(feature))
    }

    private fun marks(feature: HasFeature) = readout(feature).marks

    private fun Game.seeDragon(gameTime: Long) {
        feeds.clockTick(gameTime)
        feeds.entities(listOf(SeenEntity(9, "minecraft:ender_dragon", Vec3(0.0, 60.0, 0.0), 0.0, 0.0, "Young Dragon", emptyList())))
        feeds.tick()
    }

    private val protector = EntitySeen(36339, "minecraft:iron_golem", text("[Lv100] Endstone Protector 10M/10M"))
    private val stands = tree.feature<EquipmentDisplay>().feature.entityFilters
    private val pet = EntitySeen(12, "minecraft:armor_stand", text("[Lvl 100] Black Cat"))

    @Test
    fun `the tracker reads only what a feature that is on reads, and every feature's while a capture records`() {
        tree.feature<BossBeacon>().feature.enabled = false
        assertEquals(stands, game.entityFilters())
        tree.feature<BossBeacon>().feature.enabled = true
        assertEquals(stands + Boss.FILTERS, game.entityFilters())
        assertSame(game.entityFilters(), game.entityFilters())
        tree.features.forEach { it.enabled = false }
        assertEquals(emptyList(), game.entityFilters())
        game.tap = { _, _ -> }
        assertEquals(stands + Boss.FILTERS, game.entityFilters())
    }

    @Test
    fun `the tracker reads slayer bosses for the API only in the 5 s after the player's spawn line`() {
        tree.features.forEach { it.enabled = false }
        game.chat(0, "☠ SLAYER BOSS SPAWNING!") { chat("☠ SLAYER BOSS SPAWNING!") }
        assertEquals(listOf(Boss.SLAYERS), game.entityFilters())
        game.tick(5_000)
        assertEquals(listOf(Boss.SLAYERS), game.entityFilters())
        game.tick(5_001)
        assertEquals(emptyList(), game.entityFilters())
    }

    @Test
    fun `a feature marks the entities it reads until they are gone`() {
        tree.feature<BossBeacon>().feature.enabled = true
        game.post(0, pet)
        game.post(0, protector)
        game.tick(0)
        assertEquals(listOf(EntityBeam(36339, "Endstone Protector", Role.BAD)), marks(tree.feature<BossBeacon>()))
        game.post(50, EntityGone(36339))
        game.tick(50)
        assertEquals(emptyList(), marks(tree.feature<BossBeacon>()))
    }

    @Test
    fun `a feature switched on hears the entities the client already holds`() {
        tree.feature<BossBeacon>().feature.enabled = true
        game.post(0, protector)
        game.tick(0)
        tree.feature<BossTracer>().feature.enabled = true
        game.tick(50)
        assertEquals(listOf(Tracer(36339, Role.BAD)), marks(tree.feature<BossTracer>()))
    }

    @Test
    fun `a trailing lambda is the server check, and background work comes back on the next tick`() {
        val listener = Feature(config, "listener", Area.ANYWHERE, Store.END, "Hears entities in a test.")
        val onlyHere = DragSimOnly(config).feature.also { it.enabled = true }
        assertFalse(Game(listOf(onlyHere)) { false }.active, "Game's last parameter must stay `connected`, so `Game(features) { .. }` sets it")
        val game = Game(listOf(listener), worker = Runnable::run)
        var got = 0
        listener.background({ 7 }) { got = it }
        assertEquals(0, got)
        game.tick(0)
        assertEquals(7, got)
    }

    @Test
    fun `a feature switched on between two ticks hears an entity that comes then once`() {
        var heard = 0
        val listener = Feature(config, "listener", Area.ANYWHERE, Store.END, "Hears entities in a test.").apply {
            readEntities(*Boss.FILTERS.toTypedArray())
            on<EntitySeen> { _, _ -> heard++ }
        }
        val game = Game(listOf(listener))
        listener.enabled = false
        game.tick(0)
        listener.enabled = true
        game.post(1, protector)
        game.tick(50)
        assertEquals(1, heard)
    }

    @Test
    fun `a feature's world state starts over on a hop and its session state when the player leaves`() {
        val listener = object : HasFeature {
            override val feature = Feature(config, "listener", Area.ANYWHERE, Store.END, "Keeps state in a test.")
            var inWorld by feature.world { 0 }
            var inSession by feature.session { 0 }

            init {
                feature.line("") { _ ->
                    inWorld++
                    inSession++
                }
            }
        }
        val game = Game(listOf(listener.feature))
        val line = chat("Anything")
        game.post(0, line)
        game.post(1, WorldChanged)
        assertEquals(0 to 1, listener.inWorld to listener.inSession)

        game.post(2, line)
        listener.feature.enabled = false
        game.tick(3)
        assertEquals(0 to 2, listener.inWorld to listener.inSession)

        game.post(4, LeftServer)
        listener.feature.enabled = true
        game.tick(5)
        assertEquals(0 to 0, listener.inWorld to listener.inSession)
    }

    @Test
    fun `a part handles the events it needs beside its feature, in the order each was added`() {
        val heard = ArrayList<String>()
        val listener = object : HasFeature {
            override val feature = Feature(config, "listener", Area.ANYWHERE, Store.END, "Hears a hop in a test.")

            init {
                feature.on<WorldChanged> { _, _ -> heard += "part" }
                feature.on<WorldChanged> { _, _ -> heard += "feature" }
            }
        }
        val game = Game(listOf(listener.feature))
        game.post(0, WorldChanged)
        assertEquals(listOf("part", "feature"), heard)
    }

    @Test
    fun `a slayer spawn line in the world the player left claims no boss in the next`() {
        tree.feature<BossBeacon>().feature.enabled = true
        say(0, "☠ SLAYER BOSS SPAWNING!")
        game.post(1, WorldChanged)
        game.post(2, EntitySeen(7, "minecraft:zombie", text("☠ Revenant Horror I 1.5M/3.8M❤")))
        game.tick(2)
        assertEquals(emptyList(), marks(tree.feature<BossBeacon>()))
    }

    private val revenant = EntitySeen(7, "minecraft:zombie", text("☠ Revenant Horror I 1.5M/3.8M❤"))

    private fun ownMarks() = marks(tree.feature<BossBeacon>()).map { (it as EntityBeam).entity } to marks(tree.feature<BossTracer>()).map { (it as Tracer).entity }

    @Test
    fun `Boss Beacon switched on after the spawn line marks the boss Boss Tracer took for the player's`() {
        tree.feature<BossTracer>().feature.enabled = true
        say(0, "☠ SLAYER BOSS SPAWNING!")
        game.post(1, revenant)
        tree.feature<BossBeacon>().feature.enabled = true
        game.tick(2)
        assertEquals(listOf(7) to listOf(7), ownMarks())
    }

    @Test
    fun `switching Boss Beacon off or back on after the player left keeps Boss Tracer's claim`() {
        tree.feature<BossTracer>().feature.enabled = true
        game.post(0, LeftServer)
        say(1, "☠ SLAYER BOSS SPAWNING!")
        game.post(2, revenant)
        tree.feature<BossBeacon>().feature.enabled = true
        game.tick(3)
        assertEquals(listOf(7) to listOf(7), ownMarks())
        tree.feature<BossBeacon>().feature.enabled = false
        game.tick(4)
        assertEquals(emptyList<Int>() to listOf(7), ownMarks())
    }

    @Test
    fun `a slayer boss already in view when Boss Tracer comes on is not taken for the player's`() {
        tree.feature<BossBeacon>().feature.enabled = true
        game.post(0, EntitySeen(9, "minecraft:zombie", text("☠ Atoned Horror V 50M/50M❤")))
        say(1_000, "☠ SLAYER BOSS SPAWNING!")
        tree.feature<BossTracer>().feature.enabled = true
        game.tick(2_000)
        game.post(2_500, revenant)
        game.tick(2_500)
        assertEquals(listOf(7) to listOf(7), ownMarks())
    }

    @Test
    fun `a new world forgets every entity, since it numbers them again`() {
        tree.feature<BossBeacon>().feature.enabled = true
        game.post(0, protector)
        game.post(0, WorldChanged)
        game.tick(0)
        assertEquals(emptyList(), marks(tree.feature<BossBeacon>()))
        tree.feature<BossTracer>().feature.enabled = true
        game.tick(50)
        assertEquals(emptyList(), marks(tree.feature<BossTracer>()))
    }

    @Test
    fun `a feature that was switched off comes back knowing nothing of the world it left`() {
        val listener = SpawnListener()
        listener.game.post(0, TabList(listOf(text("Area: The End"))))
        listener.game.post(0, chat("☠ The Young Dragon has spawned!"))
        listener.game.tick(0)
        assertEquals(true, listener.spawned)

        listener.feature.enabled = false
        listener.game.tick(1_000)
        listener.feature.enabled = true
        listener.game.tick(2_000)
        assertEquals(false, listener.spawned)
    }

    @Test
    fun `a feature that is switched back on hears the tab list again`() {
        game.post(0, TabList(listOf("Area: The End", "Protector: Rising (Tier 4/5, 20)").map { text(it) }))
        game.tick(0)
        val before = assertNotNull(hud(tree.feature<ProtectorStatus>()))

        tree.feature<ProtectorStatus>().feature.enabled = false
        game.tick(1_000)
        assertNull(hud(tree.feature<ProtectorStatus>()))

        tree.feature<ProtectorStatus>().feature.enabled = true
        game.tick(2_000)
        assertEquals(before, hud(tree.feature<ProtectorStatus>()))
    }

    @Test
    fun `a feature hears a line and shows its readout only while its area and its activity both hold`() {
        val afk = ContainerOpened(5, text("AFK Rewards · 15:00"), 90)
        val closed = ContainerOpened(0, null, 46)
        val end = TabList(listOf(text("Area: The End")))
        val hub = TabList(listOf(text("Area: Hub")))
        val gates = listOf("neither" to (Area.ANYWHERE to null), "area" to (Area.END to null), "activity" to (Area.ANYWHERE to Activity.Afk::class), "both" to (Area.END to Activity.Afk::class))
        val heard = gates.map { (name, gate) ->
            var lines = 0
            val feature = Feature(config, "listener", gate.first, Store.END, "Hears a line in a test.", activity = gate.second, hud = { HudBlock(styled { body("shown") }, emptyList()) })
            feature.line("ping") { lines++ }
            val game = Game(listOf(feature), worker = Runnable::run)
            val shown = listOf(hub to closed, end to closed, hub to afk, end to afk).joinToString(" ") { (area, menu) ->
                game.post(0, listOf(area, menu, chat("ping")))
                game.tick(0)
                val readout = game.readouts.single().hud != null
                "${if (lines > 0) "heard" else "-"}/${if (readout) "shown" else "-"}".also { lines = 0 }
            }
            "$name: $shown"
        }
        assertEquals(
            listOf(
                "neither: heard/shown heard/shown heard/shown heard/shown",
                "area: -/- heard/shown -/- heard/shown",
                "activity: -/- -/- heard/shown heard/shown",
                "both: -/- -/- -/- heard/shown",
            ),
            heard,
        )
    }

    @Test
    fun `a feature locked to an area hears nothing before the server names one`() {
        val listener = SpawnListener()
        listener.game.post(0, chat("☠ The Young Dragon has spawned!"))
        listener.game.tick(0)
        assertEquals(false, listener.spawned)
    }

    @Test
    fun `an edge feature locked to an area runs only there, and stays on for the HUD`() {
        val eyes = tree.feature<EyeGuard>().feature
        assertEquals(false to true, eyes.runs to eyes.on)
        game.post(0, TabList(listOf(text("Area: The End"))))
        assertEquals(true, eyes.runs)
        game.post(1, WorldChanged)
        assertEquals(false, eyes.runs)
    }

    @Test
    fun `a feature that is switched back on hears the sidebar again`() {
        val listener = SidebarListener()
        val game = Game(listOf(listener.feature))
        game.post(0, Sidebar(lines = listOf(text("⏣ Village"))))
        listener.feature.enabled = false
        game.tick(1_000)
        listener.feature.enabled = true
        game.tick(2_000)
        assertEquals(2, listener.heard)
    }

    @Test
    fun `a feature switched off hears no event the API sends before the mod's next tick`() {
        fun heard(off: Boolean): Int {
            var heard = 0
            val listener = Feature(config, "spawn-listener", Area.END, Store.END, "Hears a dragon spawn from the API in a test.").apply { listen<DragonSpawned> { heard++ } }
            val game = Game(listOf(listener))
            game.post(0, TabList(listOf(text("Area: The End"))))
            game.tick(0)
            if (off) listener.enabled = false
            game.feeds.chat("☠ The Young Dragon has spawned!")
            game.seeDragon(1)
            return heard
        }
        assertEquals(1 to 0, heard(off = false) to heard(off = true))
    }

    private fun timeAlive(timerFromStart: Boolean): List<String>? {
        fun second(at: Long, gameTime: Long) {
            game.tick(at)
            game.feeds.time(gameTime)
            game.seeDragon(gameTime)
        }
        val timer = tree.feature<DragonTimer>()
        tree.feature<FireballAlert>().feature.enabled = true
        timer.feature.enabled = timerFromStart
        game.post(0, TabList(listOf(text("Area: The End"))))
        game.feeds.chat("☠ The Young Dragon has spawned!")
        for (s in 0L..60L) second(s * 1_000, s * 20)
        second(62_000, 60 * 20 + 5)
        timer.feature.enabled = true
        game.tick(62_050)
        game.tick(62_100)
        return rows(timer)
    }

    @Test
    fun `the dragon's time alive counts the wall clock, whatever rate the server last ran at`() {
        assertEquals(listOf("Young Dragon: 1:02"), timeAlive(timerFromStart = true))
    }

    @Test
    fun `a timer switched on mid-fight during lag shows the time since the API first saw the dragon`() {
        assertEquals(listOf("Young Dragon: 1:02"), timeAlive(timerFromStart = false))
    }

    @Test
    fun `a feature locked to an area hears the player leave the server from anywhere`() {
        var heard = 0
        val listener = Feature(config, "listener", Area.END, Store.END, "Hears the player leave in a test.").apply {
            on<LeftServer> { _, _ -> heard++ }
        }
        Game(listOf(listener)).post(0, LeftServer)
        assertEquals(1, heard)
    }

    @Test
    fun `a feature switched on after the player left the server hears none of its sidebar`() {
        val listener = SidebarListener()
        val game = Game(listOf(listener.feature))
        listener.feature.enabled = false
        game.tick(0)
        game.post(1, Sidebar(lines = listOf(text("⏣ Village"))))
        game.post(2, LeftServer)
        listener.feature.enabled = true
        game.tick(3)
        assertEquals(0, listener.heard)
    }

    @Test
    fun `the area of the world the player left does not outlive the hop`() {
        val listener = SpawnListener()
        listener.game.post(0, TabList(listOf(text("Area: The End"))))
        listener.game.post(1, WorldChanged)
        listener.game.post(2, chat("☠ The Young Dragon has spawned!"))
        listener.game.tick(2)
        assertEquals(false, listener.spawned)
    }

    @Test
    fun `off dragsim co no feature hears a line, hides it or shows a readout`() {
        val offline = object : Harness(SettingsTree(config), onDragSim = { false }) {}
        val game = offline.game
        val tab = TabList(listOf("Area: The End", "Protector: Rising (Tier 4/5, 20)").map { text(it) })
        val refusal = chat("This ability is on cooldown for 4.35s")
        game.post(0, tab)
        game.tick(0)
        assertEquals(false, game.wants(SystemMessage::class.java))
        assertEquals(true, game.post(0, refusal))
        assertEquals(emptyList(), game.readouts.mapNotNull { it.hud })

        offline.tree.feature<DragSimOnly>().feature.enabled = false
        offline.pass(1_000)
        assertNotNull(offline.hud(offline.tree.feature<ProtectorStatus>()))
        assertEquals(false, game.post(1_000, refusal))
    }

    @Test
    fun `a feature on by default tells the player once where its switch is`() {
        say(0, "This ability is on cooldown for 4.35s")
        say(1, "This ability is on cooldown for 4.30s")
        assertEquals(listOf("Hid a message from the server. Turn off Hide Cooldown Messages under Combat in /dragen to see them."), game.messages.map { (it as Notice).detail.plain })
        assertEquals(setOf("hide-cooldown-messages"), game.hidden.value.told)
    }

    @Test
    fun `a feature the player turned on hides without telling them`() {
        val hider = Feature(config, "hider", Area.ANYWHERE, Store.GENERAL, "Hides every line in a test.", default = false).apply {
            line("") { _ -> hide() }
        }
        hider.enabled = true
        val game = Game(listOf(hider))
        assertEquals(false, game.post(0, chat("Anything")))
        assertEquals(emptyList(), game.messages)
    }
}
