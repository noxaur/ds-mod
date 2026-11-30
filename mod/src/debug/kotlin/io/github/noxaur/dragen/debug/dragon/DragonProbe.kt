@file:OptIn(ExperimentalGameApi::class)

package io.github.noxaur.dragen.debug.dragon

import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.GameApi
import io.github.noxaur.dragen.api.Known
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.BossEvent
import io.github.noxaur.dragen.api.boss.ProjectileId
import io.github.noxaur.dragen.api.boss.dragon.DragonFight
import io.github.noxaur.dragen.api.boss.dragon.Dive
import io.github.noxaur.dragen.api.boss.dragon.Hover
import io.github.noxaur.dragen.api.boss.dragon.Movement
import io.github.noxaur.dragen.api.boss.dragon.Recovery
import io.github.noxaur.dragen.core.text.fixed

private const val KEPT = 10

internal fun <T : Any> Known<T>.said(show: (T) -> String) = when (this) {
    is Known.Value -> show(value)
    Known.Unknown -> "unknown"
}

internal fun Vec3.said() = "${fixed(x, 1)}, ${fixed(y, 1)}, ${fixed(z, 1)}"

/** @keep The API scans the world only while something watches it or listens, so the probe watches and listens only while on, and a listener closed here is gone from the API, so being off costs nothing. */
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
        val boss = wanted.boss.dragon
        fight = boss.watch().also { held += it }
        val events = boss.events
        held += events.onEyePlaced { record(it, "Eye placed ${it.eyesPlaced}/${it.eyesNeeded}") }
        held += events.onEyeRemoved { record(it, "Eye removed ${it.eyesPlaced}/${it.eyesNeeded}") }
        held += events.onSummoned { record(it, "Summoned, spawns at ${it.spawnTick.said { tick -> tick.whole.toString() }}") }
        held += events.onSpawned { record(it, "Spawned ${it.dragon.id} ${it.dragon.type.said { type -> type.name }}") }
        held += events.onDespawned { record(it, "${it.dragon.id} died at ${it.deathSite.said()}") }
        held += events.onAttackStarted { record(it, "${it.attack.bossId} began ${it.attack.kind.name}, ${it.attack.steps.size} steps") }
        held += events.onAttackEnded { record(it, "${it.attack.bossId} ended ${it.attack.kind.name}") }
        held += events.onStepReached { record(it, "${it.step.attackId} step ${it.step.kind.name}") }
        held += events.onProjectileAppeared {
            flying += it.projectile.id
            record(it, "${it.projectile.kind.name} appeared at ${it.projectile.position.said()}")
        }
        held += events.onProjectileGone {
            flying -= it.projectile.id
            record(it, "${it.projectile.kind.name} gone near ${it.projectile.position.said()}")
        }
        held += events.onStrike { record(it, "strike at ${it.position.said()}" + it.step?.let { step -> " (${step.kind.name})" }.orEmpty()) }
        held += events.onDebuffApplied { record(it, "debuff ${it.debuff.kind.name}") }
        held += events.onDebuffEnded { record(it, "debuff ${it.debuff.kind.name} ended") }
        held += events.onMovementStarted { record(it, "${it.bossId} ${said(it.movement)}") }
        held += events.onMovementEnded { event -> (event.movement as? Dive)?.let { record(event, "${event.bossId} dive bottomed at ${it.bottom.said { bottom -> bottom.said() }}") } }
        held += events.onEggRespawning { record(it, "Egg rebuilding") }
        held += events.onEggSpawned { record(it, "Egg whole") }
    }

    private fun said(movement: Movement) = when (movement) {
        is Dive -> "dove from ${movement.from.said()}"
        is Hover -> "hovers"
        is Recovery -> "recovers"
        else -> "flies"
    }

    private fun record(event: BossEvent, text: String) {
        lines.addFirst("${event.tick.whole}  $text")
        if (lines.size > KEPT) lines.removeLast()
    }
}
