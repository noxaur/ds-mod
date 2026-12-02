package io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices

import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.dragon.Hover
import io.github.noxaur.dragen.api.dragon.MovementStarted
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.game.Area

@OptIn(ExperimentalGameApi::class)
class ImmersiveVoices(config: DragenConfig) : HasFeature {
    override val feature = Feature(config, "immersive-voices", Area.END, Store.END, "Let each dragon speak in its own voice when it hovers.", default = false)

    init {
        feature.listen<MovementStarted> { event ->
            if (event.movement !is Hover) return@listen
            val dragon = feature.api.dragon.dragon(event.dragonId) ?: return@listen
            val type = dragon.type?.name?.lowercase()?.takeIf { it in VOICED } ?: return@listen
            feature.voice(type, dragon.position)
        }
    }

    internal companion object {
        /** @keep The dragons the jar has voice lines for, each under `sounds/voice/<name>/`. */
        val VOICED = setOf("protector", "old", "unstable", "young", "strong", "wise", "superior", "golden", "arcane", "chaotic", "berserk")
    }
}
