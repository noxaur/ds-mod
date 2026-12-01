@file:OptIn(ExperimentalGameApi::class)

package io.github.noxaur.dragen.debug.dragon

import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.GameApi
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.dragon.AttackEnded
import io.github.noxaur.dragen.api.dragon.AttackStarted
import io.github.noxaur.dragen.api.dragon.DebuffApplied
import io.github.noxaur.dragen.api.dragon.DebuffEnded
import io.github.noxaur.dragen.api.dragon.Dive
import io.github.noxaur.dragen.api.dragon.DragonDespawned
import io.github.noxaur.dragen.api.dragon.DragonEvent
import io.github.noxaur.dragen.api.dragon.DragonFight
import io.github.noxaur.dragen.api.dragon.DragonSpawned
import io.github.noxaur.dragen.api.dragon.EggRespawning
import io.github.noxaur.dragen.api.dragon.EggSpawned
import io.github.noxaur.dragen.api.dragon.EyePlaced
import io.github.noxaur.dragen.api.dragon.EyeRemoved
import io.github.noxaur.dragen.api.dragon.Flight
import io.github.noxaur.dragen.api.dragon.Hover
import io.github.noxaur.dragen.api.dragon.Movement
import io.github.noxaur.dragen.api.dragon.MovementEnded
import io.github.noxaur.dragen.api.dragon.MovementStarted
import io.github.noxaur.dragen.api.dragon.ProjectileAppeared
import io.github.noxaur.dragen.api.dragon.ProjectileGone
import io.github.noxaur.dragen.api.dragon.ProjectileId
import io.github.noxaur.dragen.api.dragon.Recovery
import io.github.noxaur.dragen.api.dragon.StepReached
import io.github.noxaur.dragen.api.dragon.Strike
import io.github.noxaur.dragen.api.dragon.Summoned
import io.github.noxaur.dragen.core.text.fixed

private const val KEPT = 10

internal fun <T : Any> T?.said(show: (T) -> String) = this?.let(show) ?: "unknown"

internal fun Vec3.said() = "${fixed(x, 1)}, ${fixed(y, 1)}, ${fixed(z, 1)}"

/** @keep The API scans the world only while something reads the dragon or listens, so the probe reads and listens only while on, and a listener closed here is gone from the API, so being off costs nothing. */
class DragonProbe(private val api: () -> GameApi) {
    private var open: GameApi? = null
    private val held = ArrayList<AutoCloseable>()
    private val lines = ArrayDeque<String>()
    private val flying = LinkedHashSet<ProjectileId>()

    var fight: DragonFight? = null
        private set

    val recent: List<String> get() = lines

    val projectiles: List<ProjectileId> get() = flying.toList()

    fun update(on: Boolean) {
        val wanted = if (on) api() else null
        if (wanted === open) return
        held.forEach(AutoCloseable::close)
        held.clear()
        lines.clear()
        flying.clear()
        fight = null
        open = wanted
        if (wanted == null) return
        val boss = wanted.dragon
        fight = boss
        held += boss.on<DragonEvent> { event ->
            if (event is ProjectileAppeared) flying += event.projectile.id
            if (event is ProjectileGone) flying -= event.projectile.id
            told(event)?.let { record(event, it) }
        }
    }

    private fun told(event: DragonEvent): String? = when (event) {
        is EyePlaced -> "Eye placed ${event.eyesPlaced}/${event.eyesNeeded}"
        is EyeRemoved -> "Eye removed ${event.eyesPlaced}/${event.eyesNeeded}"
        is Summoned -> "Summoned, spawns at ${event.spawnTick.said { tick -> tick.whole.toString() }}"
        is DragonSpawned -> "Spawned ${event.dragon.id} ${event.dragon.type.said { type -> type.name }}"
        is DragonDespawned -> "${event.dragon.id} died at ${event.deathSite.said()}"
        is AttackStarted -> "${event.attack.dragonId} began ${event.attack.kind.name}, ${event.attack.steps.size} steps"
        is AttackEnded -> "${event.attack.dragonId} ended ${event.attack.kind.name}"
        is StepReached -> "${event.step.attackId} step ${event.step.kind.name}"
        is ProjectileAppeared -> "${event.projectile.kind.name} appeared at ${event.projectile.position.said()}"
        is ProjectileGone -> "${event.projectile.kind.name} gone near ${event.projectile.position.said()}"
        is Strike -> "strike at ${event.position.said()}" + event.step?.let { step -> " (${step.kind.name})" }.orEmpty()
        is DebuffApplied -> "debuff ${event.debuff.kind.name}"
        is DebuffEnded -> "debuff ${event.debuff.kind.name} ended"
        is MovementStarted -> "${event.dragonId} ${said(event.movement)}"
        is MovementEnded -> (event.movement as? Dive)?.let { "${event.dragonId} dive bottomed at ${it.bottom.said { bottom -> bottom.said() }}" }
        is EggRespawning -> "Egg rebuilding"
        is EggSpawned -> "Egg whole"
    }

    private fun said(movement: Movement) = when (movement) {
        is Dive -> "dove from ${movement.from.said()}"
        is Hover -> "hovers"
        is Recovery -> "recovers"
        is Flight -> "flies"
    }

    private fun record(event: DragonEvent, text: String) {
        lines.addFirst("${event.tick.whole}  $text")
        if (lines.size > KEPT) lines.removeLast()
    }
}
