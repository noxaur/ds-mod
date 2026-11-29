package io.github.noxaur.dragen.api.boss.dragon

import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.TickSpan
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.AttackKind
import io.github.noxaur.dragen.api.boss.DebuffKind
import io.github.noxaur.dragen.api.boss.ProjectileKind
import io.github.noxaur.dragen.api.boss.StepKind
import io.github.noxaur.dragen.api.ticks

internal sealed interface Signal {
    data class Line(val text: String) : Signal

    data class ActionBar(val text: String) : Signal

    @OptIn(ExperimentalGameApi::class)
    data class Moved(val movement: Movement) : Signal

    data class Thrown(val entity: String, val id: Int, val at: Vec3, val velocity: Vec3) : Signal
}

internal class Beat(val after: TickSpan, val kind: StepKind)

internal interface TraitScope {
    val now: Tick

    fun begin(kind: AttackKind, lasts: TickSpan?, beats: List<Beat>)

    fun end()

    fun projectile(kind: ProjectileKind, step: StepKind, entity: Int, at: Vec3, velocity: Vec3)

    fun debuff(kind: DebuffKind, lasts: TickSpan?)
}

internal fun interface Trait {
    fun read(signal: Signal, scope: TraitScope)
}

internal class Callout(private val kind: AttackKind, private val callout: Regex, private val lasts: TickSpan?, private val beats: List<Beat>) : Trait {
    override fun read(signal: Signal, scope: TraitScope) {
        if (signal is Signal.Line && callout.containsMatchIn(signal.text)) scope.begin(kind, lasts, beats)
    }
}

internal class LineDebuff(private val kind: DebuffKind, private val line: Regex, private val lasts: TickSpan?) : Trait {
    override fun read(signal: Signal, scope: TraitScope) {
        if (signal is Signal.Line && line.containsMatchIn(signal.text)) scope.debuff(kind, lasts)
    }
}

internal class Throws(private val kind: ProjectileKind, private val step: StepKind, private val entity: String) : Trait {
    override fun read(signal: Signal, scope: TraitScope) {
        if (signal is Signal.Thrown && signal.entity == entity) scope.projectile(kind, step, signal.id, signal.at, signal.velocity)
    }
}

internal class DragonKit(val traits: List<() -> Trait> = emptyList()) {
    operator fun plus(other: DragonKit) = DragonKit(traits + other.traits)
}

internal object Kits {
    // @keep In `protector-dragon` the dragon hovers 60 ticks, lightning hits it at +20 and +40, then one bolt lands on each player at +60
    private val lightning = Callout(
        AttackKind.Lightning, Regex("""I call upon the god of thunder"""), 60.ticks,
        listOf(Beat(20.ticks, StepKind.LightningWindUp), Beat(40.ticks, StepKind.LightningWindUp), Beat(60.ticks, StepKind.Lightning)),
    )

    // @keep In `protector-dragon` the dragon hovers about 160 ticks and throws a fireball every 20 from +80
    private val fireball = Callout(AttackKind.Fireball, Regex("""FIREBALL!!$"""), 160.ticks, (80..160 step 20).map { Beat(it.ticks, StepKind.Fireball) })

    // @keep Fireballs carry no owner on the client, so the kit takes each one in the End as the dragon's
    private val fireballs = Throws(ProjectileKind.Fireball, StepKind.Fireball, "minecraft:fireball")

    // @keep In 17 of 17 callouts across 28 fights the dragon kept flying at about 1.2 blocks a tick and circled about 34 blocks out, with no stop
    private val circling = Callout(AttackKind.Circling, Regex("""You will never catch me!"""), null, emptyList())

    val COMMON = DragonKit(listOf({ lightning }, { fireball }, { fireballs }, { circling }))

    val GOLDEN = COMMON + DragonKit()

    fun of(type: DragonType) = if (type == DragonType.Golden) GOLDEN else COMMON
}
