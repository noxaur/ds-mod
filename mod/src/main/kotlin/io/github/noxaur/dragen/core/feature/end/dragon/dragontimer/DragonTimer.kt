package io.github.noxaur.dragen.core.feature.end.dragon.dragontimer

import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.dragon.Dragon
import io.github.noxaur.dragen.api.dragon.DragonId
import io.github.noxaur.dragen.api.dragon.DragonPhase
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

    private var alive: Pair<DragonId, Long>? by feature.world { null }

    fun hud(now: Long): HudBlock? = when (val phase = feature.api.dragon.phase) {
        is DragonPhase.Summoning -> feature.block { row("Eyes") { value("${phase.eyesPlaced}/${phase.eyesNeeded}") } }
        is DragonPhase.Arriving -> phase.spawnTick?.let { at -> feature.block { row("Spawning") { value("${secondsUntil(at)}s") } } }
        is DragonPhase.Fighting -> phase.dragons.firstOrNull()?.let { dragon ->
            feature.block { row("${dragon.type?.name ?: "The"} Dragon") { value(clock(now - since(dragon, now))) } }
        }
        is DragonPhase.Respawning -> phase.eggSpawnTick?.let { at -> feature.block { row("Egg") { value("${secondsUntil(at)}s") } } }
        null -> null
    }

    /** @keep The server's rate swings with its lag, so the ticks since the spawn are turned into wall time once, when
     * the timer first sees the dragon, and the wall clock counts from there. */
    private fun since(dragon: Dragon, now: Long): Long = alive?.takeIf { it.first == dragon.id }?.second
        ?: (now - feature.api.clock.realTime(feature.api.clock.tick - dragon.spawnTick).inWholeMilliseconds).also { alive = dragon.id to it }

    private fun secondsUntil(tick: Tick) = secondsLeft(feature.api.clock.realTimeUntil(tick).inWholeMilliseconds)
}
