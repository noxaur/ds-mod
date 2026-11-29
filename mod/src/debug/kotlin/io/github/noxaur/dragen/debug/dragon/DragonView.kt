@file:OptIn(ExperimentalGameApi::class)

package io.github.noxaur.dragen.debug.dragon

import io.github.noxaur.dragen.api.Box
import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.GameApi
import io.github.noxaur.dragen.api.GameClock
import io.github.noxaur.dragen.api.Known
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.TickSpan
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.Attack
import io.github.noxaur.dragen.api.boss.Projectile
import io.github.noxaur.dragen.api.boss.dragon.Dive
import io.github.noxaur.dragen.api.boss.dragon.Dragon
import io.github.noxaur.dragen.api.boss.dragon.DragonPhase
import io.github.noxaur.dragen.api.boss.dragon.Flight
import io.github.noxaur.dragen.api.boss.dragon.Hover
import io.github.noxaur.dragen.api.boss.dragon.Recovery
import io.github.noxaur.dragen.core.hud.HudBlock
import io.github.noxaur.dragen.core.hud.HudBuilder
import io.github.noxaur.dragen.core.hud.hud
import io.github.noxaur.dragen.core.text.Role
import io.github.noxaur.dragen.core.text.TextBuilder
import io.github.noxaur.dragen.core.text.fixed
import io.github.noxaur.dragen.core.text.grouped
import io.github.noxaur.dragen.core.world.Cuboid
import io.github.noxaur.dragen.core.world.Mark
import io.github.noxaur.dragen.core.world.Point
import io.github.noxaur.dragen.core.world.Segment
import io.github.noxaur.dragen.core.world.Waypoint
import io.github.noxaur.dragen.core.world.WaypointLook
import kotlin.time.DurationUnit

private const val LOOK_AHEAD = 20.0
private const val ARROW_TICKS = 10.0
private const val ARC = 8
private const val HEAD_RAY = 80.0

private class Time(val now: Tick, val clock: GameClock) {
    private val secondsPerTick = clock.realTime(TickSpan(1.0)).toDouble(DurationUnit.SECONDS)

    fun span(ticks: TickSpan) = "${fixed(ticks.ticks, 0)}t (${fixed(clock.realTime(ticks).toDouble(DurationUnit.SECONDS), 1)}s)"

    fun until(at: Tick): String = (at - now).let { if (it.ticks >= 0) "in ${span(it)}" else "${span(TickSpan(-it.ticks))} ago" }

    fun at(at: Tick) = "tick ${at.whole}, ${until(at)}"

    fun speed(velocity: Vec3) = "${fixed(velocity.length, 3)} b/t (${fixed(velocity.length / secondsPerTick, 2)} b/s)"
}

private fun Vec3.point() = Point(x, y, z)

private fun TextBuilder.known(known: Known<Tick>, time: Time) = if (known is Known.Value) value(time.at(known.value)) else muted("unknown")

private fun TextBuilder.part(label: String, show: TextBuilder.() -> Unit) {
    muted(label)
    show()
}

class DragonView(private val api: () -> GameApi, private val eye: () -> Vec3? = { null }, private val probe: DragonProbe) {
    private val aim = AimTracker()

    private fun dragons(): List<Dragon> = (probe.fight?.phase?.orNull() as? DragonPhase.Fighting)?.dragons.orEmpty()

    fun observe() {
        aim.observe(dragons(), api().clock.tick, eye())
    }

    fun block(): HudBlock {
        val api = api()
        val time = Time(api.clock.tick, api.clock)
        return hud("Dragon API") {
            row("Clock") {
                value("tick ${time.now.whole}")
                part("  tps ") { value(api.clock.tps.said { fixed(it, 1) }) }
                part("  ") { value("${fixed(api.clock.realTime(TickSpan(1.0)).toDouble(DurationUnit.MILLISECONDS), 1)} ms/tick") }
            }
            phase(probe.fight?.phase ?: Known.Unknown, time)
            val unread = api.diagnostics.unread.filterValues { it > 0 }
            row("Diagnostics") { if (unread.isEmpty()) muted("none") else value(unread.entries.joinToString(", ") { "${it.key.name}=${it.value}" }) }
            row("Events") { if (probe.recent.isEmpty()) muted("none") }
            for (line in probe.recent) line { muted("  "); body(line) }
        }
    }

    fun marks(): List<Mark> {
        val api = api()
        val fight = probe.fight ?: return emptyList()
        val now = api.clock.tick
        val marks = ArrayList<Mark>()
        for (dragon in dragons()) {
            val at = dragon.position
            marks += Waypoint(at.point(), "${dragon.id} ${dragon.type.said { it.name }}", Role.ACTION, look = WaypointLook.BOX)
            marks += Segment(at.point(), (at + dragon.velocity * ARROW_TICKS).point(), Role.GOOD)
            marks += Segment(at.point(), (at + dragon.facing * ARROW_TICKS).point(), Role.WARNING)
            marks += Segment(at.point(), dragon.positionAt(now + TickSpan(LOOK_AHEAD)).point(), Role.MUTED)
            for (hit in dragon.hitBoxes) marks += cuboid(hit.box, Role.VALUE)
            dragon.hitBoxes.firstOrNull { it.part.name == "head" }?.let { marks += Segment(it.box.center().point(), (it.box.center() + dragon.facing * HEAD_RAY).point(), Role.BAD) }
            for (aimed in aim.solutions[dragon.id].orEmpty()) marks += aimMarks(aimed)
        }
        for (id in probe.projectiles) fight.projectile(id)?.let { marks += projectileMarks(it, now) }
        return marks
    }

    private fun cuboid(box: Box, role: Role) = Cuboid(box.min.point(), box.max.point(), role)

    private fun aimMarks(aimed: Aimed): List<Mark> {
        val eye = eye() ?: return emptyList()
        val role = if (aimed.shot.reachable) Role.GOOD else Role.BAD
        val arc = (1..ARC).map { Arrow.position(eye, aimed.shot.direction * Arrow.SPEED, aimed.shot.flight * it / ARC).point() }
        return listOf(
            cuboid(boxAround(aimed.aimPoint, aimed.at.width(), aimed.at.height()), role),
            cuboid(aimed.at, Role.ACTION),
            Waypoint(aimed.aimPoint.point(), "aim ${aimed.part}", role, look = WaypointLook.LABEL),
        ) + (listOf(eye.point()) + arc).zipWithNext { a, b -> Segment(a, b, role) }
    }

    private fun projectileMarks(projectile: Projectile, now: Tick): List<Mark> {
        val here = projectile.positionAt(now)
        return listOf(
            Segment(here.point(), projectile.positionAt(now + TickSpan(LOOK_AHEAD)).point(), Role.BAD),
            Waypoint(here.point(), projectile.kind.name, Role.BAD, look = WaypointLook.BOX),
        )
    }

    private fun HudBuilder.phase(phase: Known<DragonPhase>, time: Time) {
        val now = phase.orNull()
        when (now) {
            null -> row("Phase") { muted("Unknown") }
            is DragonPhase.Summoning -> row("Phase") { value("Summoning"); part("  eyes ") { value("${now.eyesPlaced}/${now.eyesNeeded}") } }
            is DragonPhase.Arriving -> {
                row("Phase") { value("Arriving") }
                row("  spawns") { known(now.spawnTick, time) }
                row("  tower") { value(now.towerProgress.said { "${fixed(it.fraction * 100, 1)}%" }) }
            }
            is DragonPhase.Fighting -> {
                row("Phase") { value("Fighting"); part("  dragons ") { value("${now.dragons.size}") } }
                for (dragon in now.dragons) dragon(dragon, time)
            }
            is DragonPhase.Respawning -> {
                row("Phase") { value("Respawning") }
                row("  egg") { known(now.eggSpawnTick, time) }
                row("  rebuilt") { value(now.rebuildProgress.said { "${fixed(it.fraction * 100, 1)}%" }) }
                row("  death site") { value(now.deathSite.said { it.said() }) }
            }
            else -> row("Phase") { muted(now.toString()) }
        }
    }

    private fun HudBuilder.dragon(dragon: Dragon, time: Time) {
        val health = dragon.health
        val percent = if (health.max > 0) fixed(health.fraction.fraction * 100, 1) else "?"
        line { action("Dragon ${dragon.id} "); value(dragon.type.said { it.name }) }
        row("  health") { value("${grouped(health.current)}/${grouped(health.max)}"); muted(" ($percent%)") }
        row("  position") { value(dragon.position.said()) }
        row("  velocity") { value(dragon.velocity.said()); muted("  speed "); value(time.speed(dragon.velocity)) }
        row("  facing") { value(dragon.facing.said()) }
        row("  position +${fixed(LOOK_AHEAD, 0)}t") { value(dragon.positionAt(time.now + TickSpan(LOOK_AHEAD)).said()) }
        row("  hit boxes") { value("${dragon.hitBoxes.size}") }
        row("  movement") {
            when (val movement = dragon.movement.orNull()) {
                null -> muted("unknown")
                is Flight -> value("Flying")
                is Hover -> { value("Hovering"); muted(" since "); value(time.at(movement.startTick)) }
                is Recovery -> { value("Recovering"); muted(" since "); value(time.at(movement.startTick)) }
                is Dive -> { value("Diving"); muted(" since "); value(time.at(movement.startTick)) }
                else -> value(movement.toString())
            }
        }
        attack(dragon.attack, time)
        aim(dragon)
        val flying = probe.projectiles.mapNotNull { probe.fight?.projectile(it) }
        if (flying.isEmpty()) row("  projectiles") { muted("none") } else for (projectile in flying) row("  projectile") { projectile(projectile, time) }
        val debuffs = probe.fight?.debuffs.orEmpty()
        if (debuffs.isEmpty()) row("  debuffs") { muted("none") } else for (debuff in debuffs) {
            row("  debuff") { value(debuff.kind.name); muted(" since "); value(time.at(debuff.startTick)); muted(", ends "); value(debuff.endTick.said { time.at(it) }) }
        }
    }

    private fun HudBuilder.aim(dragon: Dragon) {
        val shots = aim.solutions[dragon.id].orEmpty()
        if (shots.isEmpty()) return row("  aim") { muted("no eye or no dragon path yet") }
        for (aimed in shots) row("  aim ${aimed.part}") {
            val shot = aimed.shot
            value("flight ${fixed(shot.flight, 1)}t")
            muted("  miss "); value(fixed(aimed.miss, 1))
            muted("  mode "); value(aimed.basis.name.lowercase())
            muted("  conf "); value(aimed.confidence?.let { "${fixed(it * 100, 0)}% of ${aimed.samples}" } ?: "unknown")
            if (!shot.reachable) { muted("  "); value("out of reach") }
        }
    }

    private fun HudBuilder.attack(attack: Attack?, time: Time) {
        attack ?: return row("  attack") { muted("none") }
        row("  attack") { value(attack.kind.name); muted(" since "); value(time.at(attack.startTick)) }
        row("  ends") { known(attack.endTick, time) }
        val next = attack.nextStep(time.now)
        row("  next step") { if (next == null) muted("none left") else { value(next.kind.name); muted(" "); value(time.until(next.tick)) } }
        for (step in attack.steps) {
            line { muted("    +${fixed((step.tick - attack.startTick).ticks, 0)}t "); if (step.tick > time.now) body(step.kind.name) else muted(step.kind.name + " (past)") }
        }
    }

    private fun TextBuilder.projectile(projectile: Projectile, time: Time) {
        value(projectile.kind.name)
        muted(" now "); value(projectile.positionAt(time.now).said())
        muted(" speed "); value(time.speed(projectile.velocity))
    }
}
