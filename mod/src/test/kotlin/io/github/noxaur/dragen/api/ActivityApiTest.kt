package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.core.capture.Captured
import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.game.ActionBar
import io.github.noxaur.dragen.core.game.ContainerOpened
import io.github.noxaur.dragen.core.game.EntityDied
import io.github.noxaur.dragen.harness.readCapture
import io.github.noxaur.dragen.harness.text
import java.nio.file.Path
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
        Activity.Zealots -> "Zealots"
    }

    private fun kills(fromSeconds: Double, toSeconds: Double) = kills.filter { (it.time - start) / 1000.0 in fromSeconds..toSeconds }

    private fun replay(events: List<Captured>, at: Long = events.first().time) {
        val shift = at - events.first().time
        for (captured in events) game.post(captured.time + shift, captured.event)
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
}
