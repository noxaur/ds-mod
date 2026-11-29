package io.github.noxaur.dragen.api.boss

import io.github.noxaur.dragen.api.Known
import io.github.noxaur.dragen.api.Progress
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.dragon.DragonBoss

public class Bosses internal constructor(public val dragon: DragonBoss)

@JvmInline
public value class BossId internal constructor(private val number: Long) {
    override fun toString(): String = "#$number"
}

@JvmInline
public value class AttackId internal constructor(private val number: Long) {
    override fun toString(): String = "attack $number"
}

/** @keep The game reuses an entity id for a new projectile, so a projectile has an id of the API's own, and the game's id is a separate fact. */
@JvmInline
public value class ProjectileId internal constructor(private val number: Long) {
    override fun toString(): String = "projectile $number"
}

public class Health internal constructor(public val current: Long, public val max: Long) {
    public val fraction: Progress get() = Progress(if (max <= 0) 0.0 else (current.toDouble() / max).coerceIn(0.0, 1.0))

    override fun toString(): String = "$current/$max"
}

@JvmInline
public value class AttackKind internal constructor(public val name: String) {
    public companion object {
        public val Lightning: AttackKind = AttackKind("Lightning")
        public val Fireball: AttackKind = AttackKind("Fireball")
        public val Circling: AttackKind = AttackKind("Circling")
    }
}

@JvmInline
public value class StepKind internal constructor(public val name: String) {
    public companion object {
        public val LightningWindUp: StepKind = StepKind("Lightning Wind-Up")
        public val Lightning: StepKind = StepKind("Lightning")
        public val Fireball: StepKind = StepKind("Fireball")
    }
}

@JvmInline
public value class ProjectileKind internal constructor(public val name: String) {
    public companion object {
        public val Fireball: ProjectileKind = ProjectileKind("Fireball")
    }
}

@JvmInline
public value class DebuffKind internal constructor(public val name: String)

public class AttackStep internal constructor(public val attackId: AttackId, public val index: Int, public val kind: StepKind, public val tick: Tick) {
    override fun toString(): String = "${kind.name} at ${tick.whole}"
}

public class Projectile internal constructor(
    public val id: ProjectileId,
    public val attackId: Known<AttackId>,
    public val kind: ProjectileKind,
    public val entityId: Int,
    public val position: Vec3,
    public val velocity: Vec3,
    private val seen: Tick,
) {
    public fun positionAt(tick: Tick): Vec3 = position + velocity * (tick - seen).ticks

    override fun toString(): String = "${kind.name} $id"
}

public class Attack internal constructor(
    public val id: AttackId,
    public val bossId: BossId,
    public val kind: AttackKind,
    public val startTick: Tick,
    public val endTick: Known<Tick>,
    public val steps: List<AttackStep>,
    public val projectiles: List<Projectile>,
) {
    public fun nextStep(after: Tick): AttackStep? = steps.firstOrNull { it.tick > after }

    public fun nextStep(after: Tick, kind: StepKind): AttackStep? = steps.firstOrNull { it.kind == kind && it.tick > after }

    override fun toString(): String = "${kind.name} from ${startTick.whole}"
}

/** @keep A debuff keeps a snapshot of the attack that caused it, since the debuff outlives the attack. */
public class Debuff internal constructor(public val kind: DebuffKind, public val startTick: Tick, public val endTick: Known<Tick>, public val cause: Known<Attack>) {
    override fun toString(): String = "${kind.name} from ${startTick.whole}"
}

public abstract class BossEvent internal constructor(public val tick: Tick)

public class AttackEvent internal constructor(tick: Tick, public val attack: Attack) : BossEvent(tick)

public class StepEvent internal constructor(tick: Tick, public val step: AttackStep) : BossEvent(tick)

public class ProjectileEvent internal constructor(tick: Tick, public val projectile: Projectile) : BossEvent(tick)

public class DebuffEvent internal constructor(tick: Tick, public val debuff: Debuff) : BossEvent(tick)

/** @keep One step can produce many strikes, and each links to the same step when the API finds one due. */
public class Strike internal constructor(tick: Tick, public val position: Vec3, public val attackId: Known<AttackId>, public val step: AttackStep?) : BossEvent(tick)
