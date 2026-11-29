package io.github.noxaur.dragen.api.boss.dragon

import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.Known
import io.github.noxaur.dragen.api.Subscription
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.Unread
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.AttackEvent
import io.github.noxaur.dragen.api.boss.BossEvent
import io.github.noxaur.dragen.api.boss.BossId
import io.github.noxaur.dragen.api.boss.DebuffEvent
import io.github.noxaur.dragen.api.boss.ProjectileEvent
import io.github.noxaur.dragen.api.boss.StepEvent
import io.github.noxaur.dragen.api.boss.Strike
import io.github.noxaur.dragen.api.Counts
import io.github.noxaur.dragen.api.Held

public class EyeEvent internal constructor(tick: Tick, public val eyesPlaced: Int, public val eyesNeeded: Int, public val eye: PlacedEye) : BossEvent(tick)

public class SummonedEvent internal constructor(tick: Tick, public val spawnTick: Known<Tick>) : BossEvent(tick)

public class DragonEvent internal constructor(tick: Tick, public val dragon: Dragon) : BossEvent(tick)

public class DespawnedEvent internal constructor(tick: Tick, public val dragon: Dragon, public val deathSite: Vec3) : BossEvent(tick)

@ExperimentalGameApi
public class MovementEvent internal constructor(tick: Tick, public val bossId: BossId, public val movement: Movement) : BossEvent(tick)

public class EggRespawningEvent internal constructor(tick: Tick, public val eggSpawnTick: Known<Tick>) : BossEvent(tick)

public class EggSpawnedEvent internal constructor(tick: Tick) : BossEvent(tick)

/** @keep Every listener takes one event object, so a fact can be added to an event without breaking anyone. */
public class DragonEvents internal constructor(private val bus: Bus) {
    public fun onEyePlaced(listener: (EyeEvent) -> Unit): Subscription = bus.eyePlaced.listen(listener)

    public fun onEyeRemoved(listener: (EyeEvent) -> Unit): Subscription = bus.eyeRemoved.listen(listener)

    public fun onSummoned(listener: (SummonedEvent) -> Unit): Subscription = bus.summoned.listen(listener)

    public fun onSpawned(listener: (DragonEvent) -> Unit): Subscription = bus.spawned.listen(listener)

    public fun onDespawned(listener: (DespawnedEvent) -> Unit): Subscription = bus.despawned.listen(listener)

    public fun onAttackStarted(listener: (AttackEvent) -> Unit): Subscription = bus.attackStarted.listen(listener)

    public fun onAttackEnded(listener: (AttackEvent) -> Unit): Subscription = bus.attackEnded.listen(listener)

    public fun onStepReached(listener: (StepEvent) -> Unit): Subscription = bus.stepReached.listen(listener)

    public fun onProjectileAppeared(listener: (ProjectileEvent) -> Unit): Subscription = bus.projectileAppeared.listen(listener)

    /** @keep A projectile is gone when it hit or left the client's view, and the API can't tell which. */
    public fun onProjectileGone(listener: (ProjectileEvent) -> Unit): Subscription = bus.projectileGone.listen(listener)

    public fun onStrike(listener: (Strike) -> Unit): Subscription = bus.strike.listen(listener)

    public fun onDebuffApplied(listener: (DebuffEvent) -> Unit): Subscription = bus.debuffApplied.listen(listener)

    public fun onDebuffEnded(listener: (DebuffEvent) -> Unit): Subscription = bus.debuffEnded.listen(listener)

    @ExperimentalGameApi
    public fun onMovementStarted(listener: (MovementEvent) -> Unit): Subscription = bus.movementStarted.listen(listener)

    @ExperimentalGameApi
    public fun onMovementEnded(listener: (MovementEvent) -> Unit): Subscription = bus.movementEnded.listen(listener)

    public fun onEggRespawning(listener: (EggRespawningEvent) -> Unit): Subscription = bus.eggRespawning.listen(listener)

    public fun onEggSpawned(listener: (EggSpawnedEvent) -> Unit): Subscription = bus.eggSpawned.listen(listener)
}

internal class Channel<E : BossEvent> {
    private val heard = ArrayList<(E) -> Unit>()
    private var frozen = emptyList<(E) -> Unit>()

    val listening: Boolean get() = heard.isNotEmpty()

    fun listen(listener: (E) -> Unit): Subscription {
        val each: (E) -> Unit = { listener(it) }
        heard += each
        return Held { heard.remove(each) }
    }

    fun freeze() {
        frozen = heard.toList()
    }

    fun send(event: E, failed: () -> Unit) {
        for (listener in frozen) {
            if (listener !in heard) continue
            try {
                listener(event)
            } catch (e: Exception) {
                failed()
            }
        }
    }
}

/** @keep Events are held until the tick's state is settled, so a fight read inside a listener agrees with the event, and one that throws is counted and doesn't stop the others. */
@OptIn(ExperimentalGameApi::class)
internal class Bus(private val counts: Counts) {
    val eyePlaced = Channel<EyeEvent>()
    val eyeRemoved = Channel<EyeEvent>()
    val summoned = Channel<SummonedEvent>()
    val spawned = Channel<DragonEvent>()
    val despawned = Channel<DespawnedEvent>()
    val attackStarted = Channel<AttackEvent>()
    val attackEnded = Channel<AttackEvent>()
    val stepReached = Channel<StepEvent>()
    val projectileAppeared = Channel<ProjectileEvent>()
    val projectileGone = Channel<ProjectileEvent>()
    val strike = Channel<Strike>()
    val debuffApplied = Channel<DebuffEvent>()
    val debuffEnded = Channel<DebuffEvent>()
    val movementStarted = Channel<MovementEvent>()
    val movementEnded = Channel<MovementEvent>()
    val eggRespawning = Channel<EggRespawningEvent>()
    val eggSpawned = Channel<EggSpawnedEvent>()

    private val all = listOf(
        eyePlaced, eyeRemoved, summoned, spawned, despawned, attackStarted, attackEnded, stepReached, projectileAppeared, projectileGone,
        strike, debuffApplied, debuffEnded, movementStarted, movementEnded, eggRespawning, eggSpawned,
    )

    private val queued = ArrayList<() -> Unit>()

    val listening: Boolean get() = all.any { it.listening }

    val waiting: Boolean get() = queued.isNotEmpty()

    fun <E : BossEvent> later(channel: Channel<E>, make: () -> E) {
        queued += { channel.send(make(), ::failed) }
    }

    fun drop() = queued.clear()

    fun deliver() {
        if (queued.isEmpty()) return
        val sent = ArrayList(queued)
        queued.clear()
        for (channel in all) channel.freeze()
        for (send in sent) send()
    }

    private fun failed() = counts.count(Unread.HandlerFailed)
}
