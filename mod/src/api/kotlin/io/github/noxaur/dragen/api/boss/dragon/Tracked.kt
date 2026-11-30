package io.github.noxaur.dragen.api.boss.dragon

import io.github.noxaur.dragen.api.feed.SeenPart
import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.Generation
import io.github.noxaur.dragen.api.Known
import io.github.noxaur.dragen.api.frozen
import io.github.noxaur.dragen.api.Memo
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.TickSpan
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.Attack
import io.github.noxaur.dragen.api.boss.AttackId
import io.github.noxaur.dragen.api.boss.AttackKind
import io.github.noxaur.dragen.api.boss.AttackStep
import io.github.noxaur.dragen.api.boss.BossId
import io.github.noxaur.dragen.api.boss.Health
import io.github.noxaur.dragen.api.boss.Projectile
import io.github.noxaur.dragen.api.boss.ProjectileId
import io.github.noxaur.dragen.api.boss.ProjectileKind
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal enum class HealthSource { SIDEBAR, TAB, NAMETAG, BAR }

private fun facing(yaw: Double, pitch: Double): Vec3 {
    val y = Math.toRadians(yaw)
    val p = Math.toRadians(pitch)
    return Vec3(sin(y) * cos(p), -sin(p), -cos(y) * cos(p))
}

internal class AttackState(
    val id: AttackId,
    val boss: BossId,
    val kind: AttackKind,
    val start: Tick,
    val planned: Tick?,
    val steps: List<AttackStep>,
    generation: Generation,
) {
    var ended: Tick? = null
    val projectiles = ArrayList<ProjectileState>()
    val reached = HashSet<Int>()

    fun build(): Attack = Attack(
        id, boss, kind, start, (ended ?: planned)?.let { Known.Value(it) } ?: Known.Unknown, steps, projectiles.map { it.build() }.frozen(),
    )

    val view = Memo(generation) { build() }
}

internal class ProjectileState(val id: ProjectileId, val entity: Int, val kind: ProjectileKind, generation: Generation) {
    var attack: AttackState? = null
    var position = Vec3.ZERO
    var velocity = Vec3.ZERO
    var seen = Tick(0.0)

    fun build(): Projectile = Projectile(id, attack?.let { Known.Value(it.id) } ?: Known.Unknown, kind, entity, position, velocity, seen)

    val view = Memo(generation) { build() }
}

internal class PendingStep(val step: AttackStep, val attack: AttackState)

/** @keep Where a dragon is forecast to be: straight on while it hovers or has too short a path, and otherwise around the turn of its last three positions. */
internal class Course(private val path: List<Vec3>, private val hovering: Boolean, private val velocity: Vec3, val seen: Tick, private val here: Vec3) {
    fun at(ahead: Double): Vec3 {
        val last = path.lastOrNull() ?: return here
        if (hovering || path.size < Tracked.PATH) return last + velocity * ahead
        val (a, b, c) = path.takeLast(Tracked.PATH)
        val before = atan2(b.z - a.z, b.x - a.x)
        val after = atan2(c.z - b.z, c.x - b.x)
        var turn = after - before
        while (turn > Math.PI) turn -= 2 * Math.PI
        while (turn < -Math.PI) turn += 2 * Math.PI
        val speed = hypot(c.x - b.x, c.z - b.z)
        val climb = c.y - b.y
        var x = c.x
        var z = c.z
        var heading = after
        var left = ahead
        while (left > 0) {
            val step = minOf(1.0, left)
            heading += turn * step
            x += speed * step * cos(heading)
            z += speed * step * sin(heading)
            left -= step
        }
        return Vec3(x, c.y + climb * ahead, z)
    }
}

/** @keep The client never learns a dragon's velocity, which stays at what the last velocity packet set, so velocity is
 * the change in position over the last tick, and its path starts again after a tick it went unseen. Its yaw faces away from where it flies, so its facing is turned half a turn. */
@OptIn(ExperimentalGameApi::class)
internal class Tracked(val id: BossId, val entity: Int, val traits: List<Trait>, val born: Tick, private val generation: Generation) {
    var type: Known<DragonType> = Known.Unknown
    var health: Health = Health(0, 0)
    var position: Vec3 = Vec3.ZERO
        private set
    var velocity: Vec3 = Vec3.ZERO
        private set
    var facing: Vec3 = Vec3.ZERO
        private set
    var parts: List<SeenPart> = emptyList()
        private set
    var movement: Movement = Flight(born, Known.Unknown)
        private set
    var attack: AttackState? = null
    val projectiles: MutableList<ProjectileState> = ArrayList()
    val pending: MutableList<PendingStep> = ArrayList()

    var seen: Tick = born
    var missingSince: Tick? = null
    var healthAt: Tick? = null
    var killed = false
    var bolt: Pair<Tick, PendingStep?>? = null
    val readings = HashMap<HealthSource, Pair<Long, Tick>>()
    private var falling = 0
    private var hoverEnded: Tick? = null
    private val path = ArrayDeque<Vec3>()

    fun moved(now: Tick, at: Vec3, yaw: Double, pitch: Double, seenParts: List<SeenPart>) {
        if (now - seen > ONE) path.clear()
        val change = path.lastOrNull()?.let { at - it } ?: Vec3.ZERO
        path.addLast(at)
        if (path.size > PATH) path.removeFirst()
        position = at
        velocity = change
        facing = facing(yaw, pitch)
        parts = seenParts
        seen = now
        missingSince = null
        val speed = change.length
        val current = movement
        falling = if (change.y <= DIVE_SPEED) falling + 1 else 0
        movement = when {
            path.size < 2 -> current
            current is Dive && change.y < DIVE_BOTTOM -> current
            falling >= DIVE_TICKS -> if (current is Dive) current else Dive(now, Known.Unknown, at, Known.Unknown, Known.Unknown)
            speed < HOVER_SPEED -> if (current is Hover) current else Hover(now, Known.Unknown)
            current is Hover -> Recovery(now, Known.Unknown).also { hoverEnded = now }
            current is Recovery && speed < CRUISE_SPEED && now - (hoverEnded ?: now) < RECOVERY -> current
            else -> if (current is Flight) current else Flight(now, Known.Unknown)
        }
    }

    fun build(): Dragon = Dragon(
        id, type, health, position, velocity, facing,
        parts.map { HitBox(DragonPart(it.name), it.box) }.frozen(), attack?.view?.get(), Course(path.toList(), movement is Hover, velocity, seen, position), movement,
    )

    val view = Memo(generation) { build() }

    companion object {
        const val PATH = 3
        val ONE = TickSpan(1.0)

        /** @keep In both captures the dragon's speed drops to 0 on the tick of a callout, cruises at about 1.05 blocks a tick,
         * and takes about 30 ticks to reach it again. */
        const val HOVER_SPEED = 0.02
        const val CRUISE_SPEED = 0.95

        /** @keep Across 28 fights the dragon dove 14 times, falling at least 20 blocks to about the player's height at 1.2 to
         * 2.6 blocks a tick, and climbed back at about 1.9. A turn never drops it this fast for three ticks. */
        const val DIVE_SPEED = -0.8
        const val DIVE_TICKS = 3
        const val DIVE_BOTTOM = -0.1
        val RECOVERY = TickSpan(40.0)
    }
}
