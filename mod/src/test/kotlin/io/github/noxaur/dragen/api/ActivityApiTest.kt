package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.core.capture.Captured
import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.game.ActionBar
import io.github.noxaur.dragen.core.game.ContainerOpened
import io.github.noxaur.dragen.core.game.EntityDied
import io.github.noxaur.dragen.core.game.EntitySeen
import io.github.noxaur.dragen.core.game.Hit
import io.github.noxaur.dragen.core.game.SystemMessage
import io.github.noxaur.dragen.harness.readCapture
import io.github.noxaur.dragen.harness.unjournaled
import io.github.noxaur.dragen.harness.text
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readLines
import kotlin.io.path.writeLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ActivityApiTest {
    private val game = Game(emptyList(), worker = Runnable::run)

    private val kills = readCapture(Path.of("src/test/resources/features/zealot-tracker/kills.jsonl"))
    private val start = kills.first().time

    private fun said(activity: Activity?) = when (activity) {
        null -> "nothing"
        Activity.Afk -> "AFK"
        Activity.Dragon -> "Dragon"
        Activity.Zealots -> "Zealots"
        is Activity.Slayer -> "Slayer(${activity.boss}, ${activity.tier})"
    }

    private fun kills(fromSeconds: Double, toSeconds: Double) = kills.filter { (it.time - start) / 1000.0 in fromSeconds..toSeconds }

    private fun replay(events: List<Captured>, at: Long = events.first().time) {
        val shift = at - events.first().time
        for (captured in events) post(captured.time + shift, captured)
    }

    private fun post(time: Long, captured: Captured) = game.unjournaled(time, captured.event)

    private val quests = readCapture(Path.of("src/test/resources/features/slayer-tracker/quests.jsonl"))

    private fun watch(events: List<Captured>, at: Long = events.first().time): List<String> {
        val shift = at - events.first().time
        game.tick(events.first().time + shift)
        val seen = ArrayList<String>()
        for (captured in events) {
            post(captured.time + shift, captured)
            val line = "${(captured.event as? SystemMessage)?.text?.plain?.trim() ?: captured.event.javaClass.simpleName}: ${said(game.api.activity)}"
            if (seen.lastOrNull()?.substringAfterLast(": ") != line.substringAfterLast(": ")) seen += line
        }
        return seen
    }

    @Test
    fun `a slayer quest's start reads its boss from the quest line, and its tier stays unknown`() {
        assertEquals(
            listOf("Auto-Slayer disabled.: nothing", "SLAYER QUEST STARTED!: Slayer(null, null)", "» Slay 250 Combat XP worth of Zombies.: Slayer(Revenant Horror, null)"),
            watch(quests.take(3)),
        )
    }

    @Test
    fun `the player is AFK while the afk menu is open, and doing nothing the moment it closes`() {
        val seen = ArrayList<String>()
        for (captured in readCapture(Path.of("src/test/resources/features/quieter-afk/open-and-leave.jsonl"))) {
            game.post(captured.time, captured.event)
            val opened = captured.event as? ContainerOpened ?: continue
            seen += "${opened.title?.plain ?: "inventory"}: ${said(game.api.activity)}"
        }
        val changes = seen.filterIndexed { i, line -> i == 0 || line.substringAfter(": ") != seen[i - 1].substringAfter(": ") }
        assertEquals(
            listOf(
                "inventory: nothing",
                "AFK Rewards · 15:00: AFK",
                "Compensation Rewards: nothing",
                "AFK Rewards · 15:00: AFK",
                "inventory: nothing",
                "AFK Rewards · 15:00: AFK",
                "inventory: nothing",
            ),
            changes,
            seen.joinToString("\n"),
        )
    }

    @Test
    fun `a world change ends the activity`() {
        game.post(0, ContainerOpened(5, text("AFK Rewards · 15:00"), 90))
        assertEquals(Activity.Afk, game.api.activity)
        game.feeds.worldChanged()
        assertNull(game.api.activity)
    }

    @Test
    fun `the player's own zealot kill starts Zealots`() {
        val seen = kills.map { captured ->
            game.post(captured.time, captured.event)
            "${(captured.time - start) / 1000.0}s ${captured.event.javaClass.simpleName}: ${said(game.api.activity)}"
        }
        assertEquals(
            listOf("0.0s TabList: nothing", "0.176s SystemMessage: nothing", "0.265s SystemMessage: nothing", "0.452s EntityDied: nothing", "0.452s ActionBar: Zealots"),
            seen.take(5),
        )
    }

    @Test
    fun `another player's zealot kill, and the player's own kill of anything else, start nothing`() {
        replay(kills(11.377, 11.377))
        assertEquals("[Lv55] Zealot 0/13000", (kills(11.377, 11.377).single().event as EntityDied).name.plain, "another player's kill, with no Combat XP behind it")
        replay(kills(1.095, 1.095))
        assertEquals(listOf("EntityDied", "ActionBar"), kills(1.095, 1.095).map { it.event.javaClass.simpleName }, "the player's own Watcher kill")
        val (death, bar) = kills(0.452, 0.452).map { it.event }
        // @keep No capture holds a Zealot Bruiser's death, so this one is a real zealot kill renamed as the server names the Bruiser.
        val bruiser = (death as EntityDied).copy(name = text(*death.name.spans.map { it.copy(text = it.text.replace("Zealot", "Zealot Bruiser")) }.toTypedArray()))
        game.post(start, listOf(bruiser, bar as ActionBar))
        assertNull(game.api.activity)
    }

    @Test
    fun `Zealots ends a minute after the player's last zealot kill`() {
        replay(kills(0.0, 30.0))
        val last = kills(29.951, 29.951).first().time
        game.tick(last + 59_999)
        assertEquals(Activity.Zealots, game.api.activity)
        game.tick(last + 60_000)
        assertNull(game.api.activity)
    }

    @Test
    fun `a world change ends Zealots`() {
        replay(kills(0.452, 0.452))
        assertEquals(Activity.Zealots, game.api.activity)
        game.feeds.worldChanged()
        assertNull(game.api.activity)
    }

    @Test
    fun `AFK outranks Zealots, and Zealots takes over again when the afk menu closes inside its minute`() {
        val afk = readCapture(Path.of("src/test/resources/features/quieter-afk/open-and-leave.jsonl"))
        val opened = afk.first { (it.event as? ContainerOpened)?.title?.plain?.startsWith("AFK Rewards") == true }
        val closed = afk.first { it.time > opened.time && it.event.let { event -> event is ContainerOpened && event.title == null } }
        replay(kills(0.452, 0.452), at = 0)
        game.post(10_000, opened.event)
        assertEquals(Activity.Afk, game.api.activity)
        game.post(30_000, closed.event)
        assertEquals(Activity.Zealots, game.api.activity)
        game.tick(60_000)
        assertNull(game.api.activity)
    }

    private fun line(events: List<Captured>, text: String) = events.first { (it.event as? SystemMessage)?.text?.plain?.trim() == text }

    private fun upTo(events: List<Captured>, text: String) = events.subList(0, events.indexOf(line(events, text)) + 1)

    @Test
    fun `back-to-back quests stay in Slayer from the first quest's start to a minute after the last one fails`() {
        val states = watch(quests).map { it.substringAfterLast(": ") }
        assertEquals("nothing", states.first())
        assertEquals(setOf("Slayer(null, null)", "Slayer(Revenant Horror, null)"), states.drop(1).toSet(), "a new quest's start forgets the last quest's boss until its quest line")
        val failed = line(quests, "SLAYER QUEST FAILED").time
        game.tick(failed + 59_999)
        assertEquals(Activity.Slayer("Revenant Horror", null), game.api.activity)
        game.tick(failed + 60_000)
        assertNull(game.api.activity)
    }

    @Test
    fun `a running quest keeps Slayer past a minute with no slayer line`() {
        val spawning = upTo(quests, "☠ SLAYER BOSS SPAWNING!")
        watch(spawning)
        game.tick(spawning.last().time + 10 * 60_000)
        assertEquals(Activity.Slayer("Revenant Horror", null), game.api.activity)
    }

    @Test
    fun `Slayer ends a minute after the quest completes`() {
        val complete = upTo(quests, "SLAYER QUEST COMPLETE!")
        watch(complete)
        game.tick(complete.last().time + 59_999)
        assertEquals(Activity.Slayer("Revenant Horror", null), game.api.activity)
        game.tick(complete.last().time + 60_000)
        assertNull(game.api.activity)
    }

    @Test
    fun `Slayer ends a minute after the player's boss is slain`() {
        val slain = upTo(quests, "☠ NICE! SLAYER BOSS SLAIN!")
        watch(slain)
        game.tick(slain.last().time + 60_000)
        assertNull(game.api.activity)
    }

    @Test
    fun `a quest seen first at its boss's spawn is Slayer with its boss unknown`() {
        val failed = readCapture(Path.of("src/test/resources/features/slayer-tracker/failed-quest.jsonl"))
        assertEquals(
            listOf("⚠ Revenant Sycophant has appeared!: nothing", "☠ SLAYER BOSS SPAWNING!: Slayer(null, null)"),
            watch(failed),
        )
        game.tick(line(failed, "SLAYER QUEST FAILED").time + 60_000)
        assertNull(game.api.activity)
    }

    @Test
    fun `a mob kind the catalog doesn't know leaves the boss unknown`() {
        val (started, slay) = quests.subList(1, 3).map { it.event as SystemMessage }
        // @keep No capture holds a quest for a mob kind the catalog lacks, so this is the real quest line with its mob kind renamed.
        val unknown = slay.copy(text = text(*slay.text.spans.map { it.copy(text = it.text.replace("Zombies", "Spiders")) }.toTypedArray()))
        game.tick(0)
        for (message in listOf(started, unknown)) game.chat(0, message.text.plain) { message }
        assertEquals(Activity.Slayer(null, null), game.api.activity)
    }

    @Test
    fun `Slayer outranks Zealots, and after a world change mid-quest the player reads as Zealots until the next slayer line`() {
        watch(upTo(quests, "» Slay 250 Combat XP worth of Zombies."), at = 0)
        replay(kills(0.452, 0.452), at = 1_000)
        assertEquals(Activity.Slayer("Revenant Horror", null), game.api.activity)
        game.feeds.worldChanged()
        replay(kills(0.452, 0.452), at = 2_000)
        assertEquals(Activity.Zealots, game.api.activity)
        post(3_000, line(quests, "☠ SLAYER BOSS SPAWNING!"))
        assertEquals(Activity.Slayer(null, null), game.api.activity)
    }

    private val spawn = readCapture(Path.of("src/test/resources/features/boss-tracer/slayer-boss.jsonl"))

    @Test
    fun `the player's boss spawning fills in its tier`() {
        watch(quests.take(3), at = 0)
        assertEquals(
            listOf("SLAYER QUEST STARTED!: Slayer(null, null)", "EntitySeen: Slayer(Revenant Horror, 1)", "SLAYER QUEST COMPLETE!: nothing"),
            watch(spawn, at = 10_000).also { game.tick(spawn.last().time - spawn.first().time + 70_000) }.take(2) + "SLAYER QUEST COMPLETE!: ${said(game.api.activity)}",
        )
    }

    @Test
    fun `a boss spawning names the boss when the quest line didn't`() {
        assertEquals(listOf("SLAYER QUEST STARTED!: Slayer(null, null)", "EntitySeen: Slayer(Revenant Horror, 1)"), watch(spawn).take(2))
    }

    @Test
    fun `another player's slayer boss in view fills in nothing`() {
        val beacon = readCapture(Path.of("src/test/resources/features/boss-beacon/end-and-slayer.jsonl"))
        game.tick(beacon.first().time)
        post(beacon.first().time, line(quests, "☠ SLAYER BOSS SPAWNING!"))
        val seen = watch(beacon, at = beacon.first().time + 6_000)
        assertEquals(listOf("☠ The Endstone Protector has emerged from the ground! (Tier 5/5): Slayer(null, null)", "EntitySeen: Slayer(Revenant Horror, 1)"), seen)
        assertEquals(
            listOf("☠ Voidgloom Seraph IV 2.5B/2.5B❤ 100 Hits", "☠ Revenant Horror I 1.5M/3.8M❤"),
            beacon.mapNotNull { (it.event as? EntitySeen)?.name?.plain?.takeIf { name -> name.startsWith("☠") } },
            "another player's boss came into view more than 5 s after the spawn line, and then the player's own",
        )
    }

    private val revenant = spawn.first { (it.event as? EntitySeen)?.name?.plain?.startsWith("☠ Revenant Horror") == true }

    @Test
    fun `a revenant in view after the player's quest fails is another player's, and leaves Slayer's minute alone`() {
        val failed = line(readCapture(Path.of("src/test/resources/features/slayer-tracker/failed-quest.jsonl")), "SLAYER QUEST FAILED")
        watch(upTo(quests, "☠ SLAYER BOSS SPAWNING!"), at = 0)
        post(1_000, failed)
        post(2_000, revenant)
        assertEquals(Activity.Slayer("Revenant Horror", null), game.api.activity)
        game.tick(61_000)
        assertNull(game.api.activity)
    }

    @Test
    fun `a revenant in view after a new quest starts is not yet the player's`() {
        watch(upTo(quests, "☠ SLAYER BOSS SPAWNING!"), at = 0)
        post(1_000, line(quests, "SLAYER QUEST STARTED!"))
        post(2_000, revenant)
        assertEquals(Activity.Slayer(null, null), game.api.activity)
    }

    private fun fight(fixture: Path, onFirstTick: (DragonRig) -> Unit = {}): List<String> {
        val rig = DragonRig()
        val seen = ArrayList<String>()
        rig.replay { tick ->
            if (seen.isEmpty()) onFirstTick(rig)
            val now = "$tick: ${said(rig.system.api.activity)}"
            if (seen.isEmpty() || seen.last().substringAfter(": ") != now.substringAfter(": ")) seen += now
        }.play(fixture)
        return seen
    }

    @Test
    fun `the player's own eye starts Dragon, another player's eye doesn't, and Dragon ends a minute after the player's last eye`() {
        // @keep The player places eyes 2, 3 and 5 by wall 1795822086869, Player1 and Player5 the rest, tick 26097 is the first a minute later, and the other players' eyes at 26238 start nothing.
        assertEquals(listOf("0: nothing", "24883: Dragon", "26097: nothing"), fight(Path.of("src/test/resources/api/dragon/strong-dragon-dives.jsonl")))
    }

    @Test
    fun `a dragon the player never touches leaves the activity as it was`() {
        // @keep No fixture holds a fight the player took no part in, so this one is a real fight whose eyes the player placed, written as another player's.
        val fixture = Files.createTempFile("others-fight", ".jsonl")
        fixture.writeLines(Path.of("src/test/resources/api/dragon/protector-dragon.jsonl").readLines().map { it.replace("» You placed", "» Player2 placed") })
        // @keep The kill lands at wall 1795796371411, the Protector Dragon fights from tick 233 to 1852, and tick 1199 is the first a minute after the kill.
        assertEquals(listOf("0: Zealots", "1199: nothing"), fight(fixture) { it.feed.kill("[Lv55] Zealot 0/13000") })
        Files.delete(fixture)
    }

    @Test
    fun `the player's hit on a dragon starts Dragon, a hit on anything else doesn't, and Dragon ends a minute after the last hit`() {
        game.post(0, Hit(ZOMBIE))
        assertNull(game.api.activity)
        game.post(1_000, Hit(DRAGON))
        game.post(5_000, Hit(DRAGON))
        assertEquals(Activity.Dragon, game.api.activity)
        game.tick(64_999)
        assertEquals(Activity.Dragon, game.api.activity)
        game.tick(65_000)
        assertNull(game.api.activity)
    }

    @Test
    fun `Dragon outranks Zealots, and Zealots takes over again after the fight inside its minute`() {
        replay(kills(0.0, 30.0), at = 0)
        assertEquals(Activity.Zealots, game.api.activity)
        game.post(5_000, Hit(DRAGON))
        assertEquals(Activity.Dragon, game.api.activity)
        game.tick(65_000)
        assertEquals(Activity.Zealots, game.api.activity, "the last zealot kill at 29.951 s keeps Zealots live")
        game.tick(89_951)
        assertNull(game.api.activity)
    }

    @Test
    fun `Dragon outranks Slayer, and Slayer takes over again after the fight inside its minute`() {
        val spawning = upTo(quests, "☠ SLAYER BOSS SPAWNING!")
        val complete = upTo(quests, "SLAYER QUEST COMPLETE!")
        watch(spawning)
        val hit = spawning.last().time
        game.post(hit, Hit(DRAGON))
        assertEquals(Activity.Dragon, game.api.activity)
        assertEquals(setOf("Dragon"), watch(complete.drop(spawning.size)).map { it.substringAfterLast(": ") }.toSet(), "the boss slain and the quest complete leave Dragon on top")
        game.tick(hit + 60_000)
        assertEquals(Activity.Slayer("Revenant Horror", null), game.api.activity, "the quest completed after the hit, so Slayer's minute outlasts the fight's")
        game.tick(complete.last().time + 60_000)
        assertNull(game.api.activity)
    }

    private companion object {
        // @keep The capture of 1 December 2026 records the player's hits on a slayer boss as minecraft:zombie, and their swings at the dragon aim at minecraft:ender_dragon.
        const val ZOMBIE = "minecraft:zombie"
        const val DRAGON = "minecraft:ender_dragon"
    }
}
