package io.github.noxaur.dragen.api.dragon

import io.github.noxaur.dragen.api.Counts
import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.Held
import io.github.noxaur.dragen.api.Subscription
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.Unread
import io.github.noxaur.dragen.api.Vec3

/** @keep Every listener takes one event object, so a fact can be added to an event without breaking anyone. */
public sealed interface DragonEvent {
    public val tick: Tick
}

public class EyePlaced internal constructor(override val tick: Tick, public val eyesPlaced: Int, public val eyesNeeded: Int, public val eye: PlacedEye) : DragonEvent

public class EyeRemoved internal constructor(override val tick: Tick, public val eyesPlaced: Int, public val eyesNeeded: Int, public val eye: PlacedEye) : DragonEvent

public class Summoned internal constructor(override val tick: Tick, public val spawnTick: Tick?) : DragonEvent

public class DragonSpawned internal constructor(override val tick: Tick, public val dragon: Dragon) : DragonEvent

public class DragonDespawned internal constructor(override val tick: Tick, public val dragon: Dragon, public val deathSite: Vec3) : DragonEvent

public class AttackStarted internal constructor(override val tick: Tick, public val attack: Attack) : DragonEvent

public class AttackEnded internal constructor(override val tick: Tick, public val attack: Attack) : DragonEvent

public class StepReached internal constructor(override val tick: Tick, public val step: AttackStep) : DragonEvent

public class ProjectileAppeared internal constructor(override val tick: Tick, public val projectile: Projectile) : DragonEvent

/** @keep A projectile is gone when it hit or left the client's view, and the API can't tell which. */
public class ProjectileGone internal constructor(override val tick: Tick, public val projectile: Projectile) : DragonEvent

/** @keep One step can produce many strikes, and each links to the same step when the API finds one due. */
public class Strike internal constructor(override val tick: Tick, public val position: Vec3, public val attackId: AttackId?, public val step: AttackStep?) : DragonEvent

public class DebuffApplied internal constructor(override val tick: Tick, public val debuff: Debuff) : DragonEvent

public class DebuffEnded internal constructor(override val tick: Tick, public val debuff: Debuff) : DragonEvent

@ExperimentalGameApi
public class MovementStarted internal constructor(override val tick: Tick, public val dragonId: DragonId, public val movement: Movement) : DragonEvent

@ExperimentalGameApi
public class MovementEnded internal constructor(override val tick: Tick, public val dragonId: DragonId, public val movement: Movement) : DragonEvent

public class EggRespawning internal constructor(override val tick: Tick, public val eggSpawnTick: Tick?) : DragonEvent

public class EggSpawned internal constructor(override val tick: Tick) : DragonEvent

/** @keep Events are held until the tick's state is settled, so a fight read inside a listener agrees with the event, and one that throws is counted and doesn't stop the others. */
internal class Bus(private val counts: Counts) {
    private class Listener(val type: Class<out DragonEvent>, val heard: (DragonEvent) -> Unit)

    private val listeners = ArrayList<Listener>()
    private val queued = ArrayList<() -> DragonEvent>()

    val listening: Boolean get() = listeners.isNotEmpty()

    val waiting: Boolean get() = queued.isNotEmpty()

    fun <E : DragonEvent> listen(type: Class<E>, heard: (E) -> Unit): Subscription {
        val listener = Listener(type) { heard(type.cast(it)) }
        listeners += listener
        return Held { listeners.remove(listener) }
    }

    fun later(make: () -> DragonEvent) {
        queued += make
    }

    fun drop() = queued.clear()

    fun deliver() {
        if (queued.isEmpty()) return
        val sent = queued.toList()
        queued.clear()
        val frozen = listeners.toList()
        for (make in sent) {
            val event = make()
            for (listener in frozen) {
                if (!listener.type.isInstance(event) || listener !in listeners) continue
                try {
                    listener.heard(event)
                } catch (e: Exception) {
                    counts.count(Unread.HandlerFailed)
                }
            }
        }
    }
}
