package io.github.noxaur.dragen.api.boss.dragon

import io.github.noxaur.dragen.api.Box
import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.Known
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

public class DragonBoss internal constructor(private val owner: Dragons, public val events: DragonEvents) {
    /** @keep The API scans the world only while something watches it or listens, so asking for the fight starts that, and closing it stops it. */
    public fun watch(): DragonFight = owner.watch()
}

/** @keep The only way to read the dragon's state, so forgetting to watch doesn't compile. A closed fight reads as unknown, empty and none. */
public class DragonFight internal constructor(private val owner: Dragons) : AutoCloseable {
    private var open = true

    public val phase: Known<DragonPhase> get() = if (open) owner.phase() else Known.Unknown

    public val debuffs: List<Debuff> get() = if (open) owner.debuffs() else emptyList()

    public fun dragon(id: BossId): Dragon? = if (open) owner.dragon(id) else null

    public fun attack(id: AttackId): Attack? = if (open) owner.attack(id) else null

    public fun projectile(id: ProjectileId): Projectile? = if (open) owner.projectile(id) else null

    override fun close() {
        if (!open) return
        open = false
        owner.unwatch()
    }
}

public abstract class DragonPhase internal constructor() {
    /** @keep `eyes` lists the eyes in the altar's frames, so it is empty while the API knows the count only from chat or the tab list. */
    public class Summoning internal constructor(public val eyesPlaced: Int, public val eyesNeeded: Int, public val eyes: List<PlacedEye>) : DragonPhase() {
        override fun toString(): String = "Summoning $eyesPlaced/$eyesNeeded"
    }

    public class Arriving internal constructor(public val spawnTick: Known<Tick>, public val towerProgress: Known<Progress>) : DragonPhase() {
        override fun toString(): String = "Arriving"
    }

    /** @keep The list is empty while the server says a dragon is up and the world has not shown it yet. */
    public class Fighting internal constructor(public val dragons: List<Dragon>) : DragonPhase() {
        override fun toString(): String = "Fighting ${dragons.size}"
    }

    public class Respawning internal constructor(
        public val eggSpawnTick: Known<Tick>,
        public val rebuildProgress: Known<Progress>,
        public val deathSite: Known<Vec3>,
    ) : DragonPhase() {
        override fun toString(): String = "Respawning"
    }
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
    public val type: Known<DragonType>,
    public val health: Health,
    public val position: Vec3,
    public val velocity: Vec3,
    public val facing: Vec3,
    public val hitBoxes: List<HitBox>,
    public val attack: Attack?,
    private val course: Course,
    private val moving: Movement,
) {
    @ExperimentalGameApi
    public val movement: Known<Movement> = Known.Value(moving)

    public fun positionAt(tick: Tick): Vec3 = course.at((tick - course.seen).ticks)

    override fun toString(): String = "Dragon $id"
}

@ExperimentalGameApi
public abstract class Movement internal constructor(public val startTick: Tick, public val endTick: Known<Tick>) {
    internal abstract fun ended(at: Tick): Movement
}

@ExperimentalGameApi
public class Flight internal constructor(startTick: Tick, endTick: Known<Tick>) : Movement(startTick, endTick) {
    override fun ended(at: Tick): Movement = Flight(startTick, Known.Value(at))
}

@ExperimentalGameApi
public class Hover internal constructor(startTick: Tick, endTick: Known<Tick>) : Movement(startTick, endTick) {
    override fun ended(at: Tick): Movement = Hover(startTick, Known.Value(at))
}

@ExperimentalGameApi
public class Recovery internal constructor(startTick: Tick, endTick: Known<Tick>) : Movement(startTick, endTick) {
    override fun ended(at: Tick): Movement = Recovery(startTick, Known.Value(at))
}

/** @keep The server warns of no dive, so one is told by the dragon's fall. It starts where the dragon was, and once it ends it knows where it bottomed and which purge zone it landed in or beside. */
@ExperimentalGameApi
public class Dive internal constructor(
    startTick: Tick,
    endTick: Known<Tick>,
    public val from: Vec3,
    public val bottom: Known<Vec3>,
    public val purgeZone: Known<ZoneName>,
) : Movement(startTick, endTick) {
    override fun ended(at: Tick): Movement = Dive(startTick, Known.Value(at), from, bottom, purgeZone)

    internal fun landed(at: Tick, bottom: Vec3, purge: ZoneName?): Dive =
        Dive(startTick, Known.Value(at), from, Known.Value(bottom), purge?.let { Known.Value(it) } ?: Known.Unknown)
}
