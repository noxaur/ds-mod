package io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices

import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.dragon.AttackKind
import io.github.noxaur.dragen.api.dragon.AttackStarted
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.game.Area

@OptIn(ExperimentalGameApi::class)
class ImmersiveVoices(config: DragenConfig) : HasFeature {
    override val feature = Feature(config, "immersive-voices", Area.END, Store.END, "Let each dragon speak its attack's line in its own voice.", default = false)

    init {
        feature.listen<AttackStarted> { event ->
            val line = LINES[event.attack.kind] ?: return@listen
            val dragon = feature.api.dragon.dragon(event.attack.dragonId) ?: return@listen
            val type = dragon.type?.name?.lowercase()?.takeIf { it in VOICED } ?: return@listen
            feature.voice(type, line, dragon.position)
        }
    }

    internal companion object {
        /** @keep The dragons the jar has voice lines for, each under `sounds/voice/<name>/`. */
        val VOICED = setOf("protector", "old", "unstable", "young", "strong", "wise", "superior", "golden", "arcane", "chaotic", "berserk")

        /** @keep The server calls Lightning with `I call upon the god of thunder.. Kill them all!`, Fireball with `You are weak young padowan, you will never kill me. FIREBALL!!` and Circling with `You will never catch me!`, the lines the clips say. */
        val LINES = mapOf(AttackKind.Lightning to "thunder", AttackKind.Fireball to "fireball", AttackKind.Circling to "catch")
    }
}
