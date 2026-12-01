package io.github.noxaur.dragen.core.feature.end.dragon.fireballalert

import io.github.noxaur.dragen.api.boss.AttackKind
import io.github.noxaur.dragen.api.boss.dragon.DragonEvents
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.text.text

class FireballAlert(config: DragenConfig) : HasFeature {
    override val feature = Feature(config, "fireball-alert", Area.END, Store.END, "Warn you just before a dragon throws fireballs.")

    init {
        feature.listen(DragonEvents::onAttackStarted) { event ->
            if (event.attack.kind != AttackKind.Fireball) return@listen
            val type = feature.api.dragon.dragon(event.attack.bossId)?.type
            feature.alert(text { warning("Fireball") }, text { value(type?.let { "${it.name} Dragon" } ?: "The dragon"); body(" is throwing fireballs.") })
        }
    }
}
