package io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices

import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.boss.dragon.Hover
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.game.Area

@OptIn(ExperimentalGameApi::class)
class ImmersiveVoices(config: DragenConfig) : HasFeature {
    override val feature = Feature(config, "immersive-voices", Area.END, Store.END, "Let each dragon speak in its own voice when it hovers.", default = false)

    init {
        feature.listen { api ->
            val boss = api.boss.dragon
            val fight = boss.watch()
            val hovers = boss.events.onMovementStarted { event ->
                if (event.movement !is Hover) return@onMovementStarted
                val dragon = fight.dragon(event.bossId) ?: return@onMovementStarted
                val type = dragon.type.orNull()?.name?.lowercase()?.takeIf { it in VOICED } ?: return@onMovementStarted
                feature.voice(type, dragon.position)
            }
            AutoCloseable {
                hovers.close()
                fight.close()
            }
        }
    }

    internal companion object {
        /** @keep The dragons the jar has voice lines for, each under `sounds/voice/<name>/`. */
        val VOICED = setOf("protector", "old", "unstable", "young", "strong", "wise", "superior", "golden", "arcane", "chaotic", "berserk")
    }
}
