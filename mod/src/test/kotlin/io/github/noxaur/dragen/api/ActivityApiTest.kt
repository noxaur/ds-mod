package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.game.ContainerOpened
import io.github.noxaur.dragen.harness.readCapture
import io.github.noxaur.dragen.harness.text
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ActivityApiTest {
    private val game = Game(emptyList(), worker = Runnable::run)

    private fun said(activity: Activity?) = when (activity) {
        null -> "nothing"
        Activity.Afk -> "AFK"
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
}
