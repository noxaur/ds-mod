package io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices

import io.github.noxaur.dragen.api.DragonRig
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.feature.Voice
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImmersiveVoicesTest {
    private val voices = ImmersiveVoices(DragenConfig()).apply { feature.enabled = true }
    private val game = Game(listOf(voices.feature), worker = Runnable::run)
    private val rig = DragonRig(game.system)

    private fun play(): List<Voice> {
        game.tick(0)
        val heard = ArrayList<Voice>()
        rig.replay { heard += game.messages.filterIsInstance<Voice>(); game.messages.clear() }.play(Path.of("src/test/resources/api/dragon/protector-dragon.jsonl"))
        return heard
    }

    @Test
    fun `the Protector speaks from where it stops each time it hovers to cast`() {
        val heard = play()

        assertEquals(4, heard.size, "the capture has the Protector hover four times, once per cast")
        assertTrue(heard.all { it.speaker == "protector" && it.feature == "immersive-voices" })
        assertTrue(heard.all { it.at.y > 0 }, "a voice is placed at the dragon, not at the origin")
    }

    @Test
    fun `it is off until the player turns it on`() {
        assertEquals(false, ImmersiveVoices(DragenConfig()).feature.enabled)
    }

    @Test
    fun `a switched off feature stops the API listening, so no dragon speaks`() {
        voices.feature.enabled = false

        assertEquals(emptyList(), play())
    }
}
