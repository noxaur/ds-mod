package io.github.noxaur.dragen.api.dragon

import io.github.noxaur.dragen.api.Box
import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.Subscription
import io.github.noxaur.dragen.api.Progress
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.world.ZoneName
import kotlin.time.Duration

/** @keep Reading the dragon keeps the API scanning the world for it, so there is nothing to open or close, and a reader that stops reading stops the scan two ticks later. */
public class DragonFight internal constructor(private val owner: Dragons) {
    /** @keep A listener keeps the API scanning until its subscription is closed. Listening to DragonEvent hears every kind. */
    public fun <E : DragonEvent> on(type: Class<E>, listener: (E) -> Unit): Subscription = owner.bus.listen(type, listener)

    public inline fun <reified E : DragonEvent> on(noinline listener: (E) -> Unit): Subscription = on(E::class.java, listener)

    /** @keep Null while the API can't tell where the fight stands, such as outside the End. */
    public val phase: DragonPhase? get() = owner.read { phase() }

    public val debuffs: List<Debuff> get() = owner.read { debuffs() }

    public fun dragon(id: DragonId): Dragon? = owner.read { dragon(id) }

    public fun attack(id: AttackId): Attack? = owner.read { attack(id) }

    public fun projectile(id: ProjectileId): Projectile? = owner.read { projectile(id) }
}

public sealed interface DragonPhase {
    /** @keep `eyes` lists the eyes in the altar's frames, so it is empty while the API knows the count only from chat or the tab list. */
    public data class Summoning(public val eyesPlaced: Int, public val eyesNeeded: Int, public val eyes: List<PlacedEye>) : DragonPhase

    public data class Arriving(public val spawnTick: Tick?, public val towerProgress: Progress?) : DragonPhase

    /** @keep The list is empty while the server says a dragon is up and the world has not shown it yet. */
    public data class Fighting(public val dragons: List<Dragon>) : DragonPhase

    public data class Respawning(public val eggSpawnTick: Tick?, public val rebuildProgress: Progress?, public val deathSite: Vec3?) : DragonPhase
}

@JvmInline
public value class DragonType internal constructor(public val name: String) {
    public companion object {
        public val Golden: DragonType = DragonType("Golden")
    }
}

/** @keep These are the part names the game reports for a dragon's hit boxes. */
@JvmInline
public value class DragonPart internal constructor(public val name: String) {
    public companion object {
        public val Head: DragonPart = DragonPart("head")
        public val Neck: DragonPart = DragonPart("neck")
        public val Body: DragonPart = DragonPart("body")
        public val Wing: DragonPart = DragonPart("wing")
        public val Tail: DragonPart = DragonPart("tail")
    }
}

public class HitBox internal constructor(public val part: DragonPart, public val box: Box)

@OptIn(ExperimentalGameApi::class)
public class Dragon internal constructor(
    public val id: DragonId,
    /** @keep The game's entity id, so a mark attached to it is drawn where the dragon is in each frame. */
    public val entity: Int,
    /** @keep Measured on the wall clock since the API first saw the dragon, because ticks turned into time at a lagging
     * server's rate drift by minutes. */
    public val alive: Duration,
    public val type: DragonType?,
    public val health: Health,
    public val position: Vec3,
    public val velocity: Vec3,
    public val facing: Vec3,
    public val hitBoxes: List<HitBox>,
    public val attack: Attack?,
    private val course: Course,
    @property:ExperimentalGameApi
    public val movement: Movement,
) {

    public fun positionAt(tick: Tick): Vec3 = course.at((tick - course.seen).ticks)

    override fun toString(): String = "Dragon $id"
}

@ExperimentalGameApi
public sealed interface Movement {
    public val startTick: Tick
    public val endTick: Tick?
}

@ExperimentalGameApi
public data class Flight(override val startTick: Tick, override val endTick: Tick?) : Movement

@ExperimentalGameApi
public data class Hover(override val startTick: Tick, override val endTick: Tick?) : Movement

@ExperimentalGameApi
public data class Recovery(override val startTick: Tick, override val endTick: Tick?) : Movement

/** @keep The server warns of no dive, so one is told by the dragon's fall. It starts where the dragon was, and once it ends it knows where it bottomed and which purge zone it landed in or beside. */
@ExperimentalGameApi
public data class Dive(
    override val startTick: Tick,
    override val endTick: Tick?,
    public val from: Vec3,
    public val bottom: Vec3?,
    public val purgeZone: ZoneName?,
) : Movement

@OptIn(ExperimentalGameApi::class)
internal fun Movement.ended(at: Tick): Movement = when (this) {
    is Flight -> copy(endTick = at)
    is Hover -> copy(endTick = at)
    is Recovery -> copy(endTick = at)
    is Dive -> copy(endTick = at)
}
