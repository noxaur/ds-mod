package io.github.noxaur.dragen.core.feature.end.dragon.dragontimer

import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.boss.dragon.DragonPhase
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.hud.HudBlock
import io.github.noxaur.dragen.core.text.clock
import io.github.noxaur.dragen.core.text.secondsLeft

class DragonTimer(config: DragenConfig) : HasFeature {
    override val feature = Feature(config, "dragon-timer", Area.END, Store.END, "Show the egg timer, the eyes placed and the dragon's time alive.", hud = ::hud)

    fun hud(now: Long): HudBlock? = when (val phase = feature.api.dragon.phase) {
        is DragonPhase.Summoning -> feature.block { row("Eyes") { value("${phase.eyesPlaced}/${phase.eyesNeeded}") } }
        is DragonPhase.Arriving -> phase.spawnTick?.let { at -> feature.block { row("Spawning") { value("${secondsUntil(at)}s") } } }
        is DragonPhase.Fighting -> phase.dragons.firstOrNull()?.let { dragon ->
            val alive = feature.api.clock.realTime(feature.api.clock.tick - dragon.spawnTick)
            feature.block { row("${dragon.type?.name ?: "The"} Dragon") { value(clock(alive.inWholeMilliseconds)) } }
        }
        is DragonPhase.Respawning -> phase.eggSpawnTick?.let { at -> feature.block { row("Egg") { value("${secondsUntil(at)}s") } } }
        null -> null
    }

    private fun secondsUntil(tick: Tick) = secondsLeft(feature.api.clock.realTimeUntil(tick).inWholeMilliseconds)
}
