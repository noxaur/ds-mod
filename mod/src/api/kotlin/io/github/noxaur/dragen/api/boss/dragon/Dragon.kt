package io.github.noxaur.dragen.api.boss.dragon

import io.github.noxaur.dragen.api.Box
import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.Progress
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.Attack
import io.github.noxaur.dragen.api.boss.AttackId
import io.github.noxaur.dragen.api.boss.BossId
import io.github.noxaur.dragen.api.boss.Debuff
import io.github.noxaur.dragen.api.boss.Health
import io.github.noxaur.dragen.api.boss.Projectile
import io.github.noxaur.dragen.api.boss.ProjectileId
import io.github.noxaur.dragen.api.world.ZoneName

/** @keep Reading the dragon keeps the API scanning the world for it, so there is nothing to open or close, and a reader that stops reading stops the scan two ticks later. */
public class DragonBoss internal constructor(private val owner: Dragons, public val events: DragonEvents) {
    /** @keep Null while the API can't tell where the fight stands, such as outside the End. */
    public val phase: DragonPhase? get() = owner.read { phase() }

    public val debuffs: List<Debuff> get() = owner.read { debuffs() }

    public fun dragon(id: BossId): Dragon? = owner.read { dragon(id) }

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
    public val id: BossId,
    /** @keep The game's entity id, so a mark attached to it is drawn where the dragon is in each frame. */
    public val entity: Int,
    public val spawnTick: Tick,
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
public abstract class Movement internal constructor(public val startTick: Tick, public val endTick: Tick?) {
    internal abstract fun ended(at: Tick): Movement
}

@ExperimentalGameApi
public class Flight internal constructor(startTick: Tick, endTick: Tick?) : Movement(startTick, endTick) {
    override fun ended(at: Tick): Movement = Flight(startTick, at)
}

@ExperimentalGameApi
public class Hover internal constructor(startTick: Tick, endTick: Tick?) : Movement(startTick, endTick) {
    override fun ended(at: Tick): Movement = Hover(startTick, at)
}

@ExperimentalGameApi
public class Recovery internal constructor(startTick: Tick, endTick: Tick?) : Movement(startTick, endTick) {
    override fun ended(at: Tick): Movement = Recovery(startTick, at)
}

/** @keep The server warns of no dive, so one is told by the dragon's fall. It starts where the dragon was, and once it ends it knows where it bottomed and which purge zone it landed in or beside. */
@ExperimentalGameApi
public class Dive internal constructor(
    startTick: Tick,
    endTick: Tick?,
    public val from: Vec3,
    public val bottom: Vec3?,
    public val purgeZone: ZoneName?,
) : Movement(startTick, endTick) {
    override fun ended(at: Tick): Movement = Dive(startTick, at, from, bottom, purgeZone)

    internal fun landed(at: Tick, bottom: Vec3, purge: ZoneName?): Dive =
        Dive(startTick, at, from, bottom, purge)
}
