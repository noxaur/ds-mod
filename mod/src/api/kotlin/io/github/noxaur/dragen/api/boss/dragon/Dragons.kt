package io.github.noxaur.dragen.api.boss.dragon

import io.github.noxaur.dragen.api.feed.Area
import io.github.noxaur.dragen.api.feed.SeenBossBar
import io.github.noxaur.dragen.api.feed.SeenEntity
import io.github.noxaur.dragen.api.feed.Watch
import io.github.noxaur.dragen.api.ExperimentalGameApi
import io.github.noxaur.dragen.api.GameClock
import io.github.noxaur.dragen.api.Generation
import io.github.noxaur.dragen.api.Known
import io.github.noxaur.dragen.api.frozen
import io.github.noxaur.dragen.api.Player
import io.github.noxaur.dragen.api.Progress
import io.github.noxaur.dragen.api.Counts
import io.github.noxaur.dragen.api.Tick
import io.github.noxaur.dragen.api.TickSpan
import io.github.noxaur.dragen.api.Unread
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.boss.Attack
import io.github.noxaur.dragen.api.boss.AttackEvent
import io.github.noxaur.dragen.api.boss.AttackId
import io.github.noxaur.dragen.api.boss.AttackKind
import io.github.noxaur.dragen.api.boss.AttackStep
import io.github.noxaur.dragen.api.boss.BossId
import io.github.noxaur.dragen.api.boss.Debuff
import io.github.noxaur.dragen.api.boss.DebuffEvent
import io.github.noxaur.dragen.api.boss.DebuffKind
import io.github.noxaur.dragen.api.boss.Health
import io.github.noxaur.dragen.api.boss.Projectile
import io.github.noxaur.dragen.api.boss.ProjectileEvent
import io.github.noxaur.dragen.api.boss.ProjectileId
import io.github.noxaur.dragen.api.boss.ProjectileKind
import io.github.noxaur.dragen.api.boss.StepEvent
import io.github.noxaur.dragen.api.boss.StepKind
import io.github.noxaur.dragen.api.boss.Strike
import io.github.noxaur.dragen.api.ticks
import io.github.noxaur.dragen.api.world.BlockArea
import kotlin.math.abs

private val CODES = Regex("§.")

private fun amount(written: String): Long? {
    val scale = when (written.lastOrNull()) {
        'k' -> 1_000.0
        'M' -> 1_000_000.0
        'B' -> 1_000_000_000.0
        else -> 1.0
    }
    val digits = written.trimEnd('k', 'M', 'B').replace(",", "")
    return digits.toDoubleOrNull()?.let { (it * scale).toLong() }
}

private class Throw(val id: Int, var at: Vec3, var projectile: ProjectileState?)

internal sealed interface Phase {
    data object Unknown : Phase

    data class Summoning(val eyes: Int, val needed: Int) : Phase

    data class Arriving(val spawns: Known<Tick>, val tower: Known<Progress>) : Phase

    data object Fighting : Phase

    data class Respawning(val egg: Known<Tick>, val rebuilt: Known<Progress>, val deathSite: Known<Vec3>) : Phase
}

@OptIn(ExperimentalGameApi::class)
internal class Dragons(private val clock: GameClock, private val counts: Counts) : Area {
    override val name: String = "dragon"

    private val generation = Generation()
    private val bus = Bus(counts)
    val events = DragonEvents(bus)

    private var last = Tick(0.0)
    private var ticking: Tick? = null

    /** @keep What is seen between two folds belongs to the next tick. Edge moves the clock before it feeds the world, so a
     * clock ahead of the last fold is that tick, and a new world's first sightings carry its own time. */
    private val forming: Tick get() = ticking ?: if (clock.tick != last) clock.tick else last + ONE

    private var phase: Phase = Phase.Unknown

    private fun count(unread: Unread) = counts.count(unread)

    private var watchers = 0

    private var altar = Altar()
    private val dragons = LinkedHashMap<Int, Tracked>()
    private val attacks = LinkedHashMap<AttackId, AttackState>()
    private val debuffList = ArrayList<Debuff>()
    private val throws = HashMap<Int, Throw>()
    private val bolts = HashSet<Int>()
    private val dead = HashSet<Int>()
    private val disagreed = HashSet<Set<String>>()
    private var next = 0L
    private var nextAttack = 0L
    private var nextProjectile = 0L

    private var inEnd = false
    private var tabEyes: Pair<Int, Int>? = null
    private var self: String? = null
    private val said = ArrayList<Pair<Known<Player>, EyeKind>>()
    private var tabDragon = false
    private var tabEgg = false
    private var tabTypes = emptyMap<String, Long>()
    private var barTypes = emptyList<Pair<String, Double>>()
    private var sidebarHp: Long? = null
    private var chatType: String? = null
    private var chatSpawnAt: Tick? = null
    private var announced = false
    private var chatDespawnAt: Tick? = null
    private var chatEgg: Tick? = null
    private var summonedAt: Tick? = null
    private var fullAt: Tick? = null
    private var despawnedAt: Tick? = null
    private var deathSite: Vec3? = null
    private var eyesChanged = Tick(0.0)
    private var tabChanged = Tick(0.0)

    fun watch(): DragonFight {
        watchers++
        return DragonFight(this)
    }

    fun unwatch() {
        watchers--
    }

    fun phase(): Known<DragonPhase> = when (val now = phase) {
        Phase.Unknown -> Known.Unknown
        is Phase.Summoning -> Known.Value(DragonPhase.Summoning(now.eyes, now.needed, if (altar.known) altar.placedEyes else emptyList()))
        is Phase.Arriving -> Known.Value(DragonPhase.Arriving(now.spawns, now.tower))
        Phase.Fighting -> Known.Value(DragonPhase.Fighting(dragons.values.map { it.view.get() }))
        is Phase.Respawning -> Known.Value(DragonPhase.Respawning(now.egg, now.rebuilt, now.deathSite))
    }

    fun debuffs(): List<Debuff> = debuffList.toList()

    fun dragon(id: BossId): Dragon? = dragons.values.firstOrNull { it.id == id }?.view?.get()

    fun attack(id: AttackId): Attack? = attacks[id]?.view?.get()

    fun projectile(id: ProjectileId): Projectile? = throws.values.firstOrNull { it.projectile?.id == id }?.projectile?.view?.get()

    private var watching = Watch.NOTHING

    override val wanted: Watch
        get() {
            val wanted = watchers > 0 || bus.listening
            val area = altar.area
            if (!wanted && watching !== Watch.NOTHING) unseen()
            if (!wanted) watching = Watch.NOTHING
            else if (watching === Watch.NOTHING || watching.areas.firstOrNull() != area) watching = Watch(BLOCKS, listOfNotNull(area), ENTITIES)
            return watching
        }

    /** @keep Once the API stops scanning, what it last saw in the world goes stale, so a dragon that left meanwhile would
     * still be fought on the next watch, and an eye taken meanwhile would be told as taken then. It forgets the world's
     * altar, dragons and what they threw, and the next scan rebuilds them. */
    private fun unseen() {
        altar = Altar()
        dragons.clear()
        attacks.clear()
        throws.clear()
        bolts.clear()
        generation.fold()
    }

    override fun block(x: Int, y: Int, z: Int, state: String) = altar.block(x, y, z, state)

    override fun chat(text: String) {
        val plain = text.replace(CODES, "")
        val now = forming
        SPAWNED.matchEntire(plain)?.let {
            chatType = it.groupValues[1]
            chatSpawnAt = now
            announced = true
            return
        }
        DESPAWNED.matchEntire(plain)?.let {
            chatDespawnAt = now
            announced = false
            if (dragons.isEmpty()) despawnedAt = now
            return
        }
        PLACED.matchEntire(plain)?.let {
            val (eyes, needed) = it.groupValues[3].toInt() to it.groupValues[4].toInt()
            if (eyes == needed) fullAt = now
            val placer = placer(it.groupValues[1])
            val kind = EyeKind(it.groupValues[2])
            if (altar.known) said += placer to kind
            else bus.later(bus.eyePlaced) { EyeEvent(now, eyes, needed, PlacedEye(Known.Unknown, placer, Known.Value(kind))) }
            return
        }
        if (plain == EGG_SPAWNED) {
            altar.eggSpawned()
            return
        }
        RESPAWNING.matchEntire(plain)?.let { chatEgg = now + TickSpan((it.groupValues[1].toDoubleOrNull() ?: return) * TICKS_PER_SECOND); return }
        val callout = CALLOUT.matchEntire(plain) ?: return
        val dragon = dragons.values.firstOrNull { it.type == Known.Value(DragonType(callout.groupValues[1])) } ?: dragons.values.firstOrNull() ?: return
        if (read(dragon, Signal.Line(callout.groupValues[2]))) return
        count(Unread.Callout)
        Scope(dragon).begin(AttackKind(callout.groupValues[2]), null, emptyList())
    }

    override fun tabList(rows: List<String>) {
        val info = rows.mapNotNull { row -> row.trim().split(": ", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val area = info["Area"]
        inEnd = area == END
        val eyes = info["Eyes Placed"]?.let(EYES::matchEntire)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        if (eyes != tabEyes) tabChanged = forming
        tabEyes = eyes
        tabDragon = info["Dragon"] == "Spawned"
        tabEgg = info["Egg"] == "Respawning"
        val start = rows.indexOfFirst { it.trim() == "Dragons:" }
        tabTypes = if (start < 0) emptyMap() else rows.drop(start + 1).map(String::trim).takeWhile { it.isNotEmpty() }
            .mapNotNull(TAB_DRAGON::matchEntire).associate { it.groupValues[1] to (amount(it.groupValues[2]) ?: 0) }
    }

    override fun sidebar(lines: List<String>) {
        sidebarHp = lines.firstNotNullOfOrNull { SIDEBAR_HP.matchEntire(it.trim())?.groupValues?.get(1)?.let(::amount) }
    }

    override fun bossBars(bars: List<SeenBossBar>) {
        barTypes = bars.mapNotNull { bar -> BAR_DRAGON.matchEntire(bar.name.replace(CODES, "").trim())?.let { it.groupValues[1] to bar.progress } }
    }

    override fun entities(seen: List<SeenEntity>) {
        val now = forming
        val present = HashSet<Int>()
        for (entity in seen) {
            present += entity.id
            when (entity.type) {
                DRAGON -> if (entity.id !in dead) dragon(entity, now)
                LIGHTNING -> if (bolts.add(entity.id)) lightning(entity.position, now)
                else -> thrown(entity, now)
            }
        }
        bolts.retainAll(present)
        for (dragon in dragons.values) if (dragon.entity !in present && dragon.missingSince == null) dragon.missingSince = now
        val gone = throws.keys - present
        for (id in gone) {
            val projectile = throws.remove(id)?.projectile ?: continue
            for (dragon in dragons.values) dragon.projectiles.remove(projectile)
            projectile.attack?.projectiles?.remove(projectile)
            val last = projectile.build()
            bus.later(bus.projectileGone) { ProjectileEvent(now, last) }
        }
    }

    private fun dragon(entity: SeenEntity, now: Tick) {
        val dragon = dragons.getOrPut(entity.id) {
            Tracked(BossId(next++), entity.id, Kits.of(DragonType(chatType ?: "")).traits.map { it() }, now, generation).also {
                val announced = chatSpawnAt?.let { at -> now - at <= MATCH } == true || phase is Phase.Arriving
                if (announced) bus.later(bus.spawned) { DragonEvent(now, it.view.get()) }
            }
        }
        val before = dragon.movement
        dragon.moved(now, entity.position, entity.yaw, entity.pitch, entity.parts)
        NAMETAG.find(entity.name)?.let { tag ->
            val max = amount(tag.groupValues[2]) ?: return@let
            val shown = amount(tag.groupValues[1]) ?: return@let
            if (shown == 0L) dragon.killed = true
            if (dragon.health.max != max) dragon.health = Health(dragon.health.current.takeIf { it > 0 } ?: max, max)
            reading(dragon, HealthSource.NAMETAG, shown, now)
        }
        val moving = dragon.movement
        if (before::class != moving::class) {
            val bottom = dragon.position - dragon.velocity
            val over = if (before is Dive) before.landed(now, bottom, Purge.of(bottom)?.zone?.name) else before.ended(now)
            bus.later(bus.movementEnded) { MovementEvent(now, dragon.id, over) }
            bus.later(bus.movementStarted) { MovementEvent(now, dragon.id, moving) }
            if (moving is Hover) read(dragon, Signal.Moved(moving))
            if (moving is Dive) dragon.attack?.takeIf { it.kind == AttackKind.Circling }?.let { Scope(dragon).end() }
        }
    }

    /** @keep A bolt lands on a step of the attack that called it, the wind-ups on the dragon and the strike on each player in
     * the same tick, so its step names it, and a bolt no step is due for is linked to none. */
    private fun lightning(at: Vec3, now: Tick) {
        val dragon = dragons.values.minByOrNull { (it.position - at).length } ?: return
        val due = due(dragon, now) { it in BOLTS }
        val match = due ?: dragon.bolt?.takeIf { it.first == now }?.second
        dragon.bolt = now to match
        due?.let { dragon.pending.remove(it) }
        val attack = match?.attack?.id?.let { Known.Value(it) } ?: Known.Unknown
        bus.later(bus.strike) { Strike(now, at, attack, match?.step) }
    }

    private fun due(dragon: Tracked, now: Tick, kind: (StepKind) -> Boolean): PendingStep? = dragon.pending
        .filter { kind(it.step.kind) }
        .map { it to abs((it.step.tick - now).ticks) }
        .filter { it.second <= DUE.ticks }
        .minByOrNull { it.second }?.first

    private fun thrown(entity: SeenEntity, now: Tick) {
        val known = throws[entity.id]
        if (known == null) {
            throws[entity.id] = Throw(entity.id, entity.position, null)
            return
        }
        if (known.projectile == null) {
            val velocity = entity.position - known.at
            if (velocity == Vec3.ZERO) return
            val dragon = dragons.values.minByOrNull { (it.position - known.at).length } ?: return
            if (!read(dragon, Signal.Thrown(entity.type, entity.id, known.at, velocity))) return
            known.projectile = dragon.projectiles.lastOrNull()
        }
        known.projectile?.let {
            it.position = entity.position
            it.seen = now
        }
        known.at = entity.position
    }

    private fun read(dragon: Tracked, signal: Signal): Boolean {
        val scope = Scope(dragon)
        for (trait in dragon.traits) trait.read(signal, scope)
        return scope.acted
    }

    private fun finish(dragon: Tracked, state: AttackState, now: Tick) {
        state.ended = now
        dragon.attack = null
        val over = state.build()
        bus.later(bus.attackEnded) { AttackEvent(now, over) }
    }

    private inner class Scope(private val dragon: Tracked) : TraitScope {
        var acted = false
        override val now: Tick get() = clock.tick

        override fun begin(kind: AttackKind, lasts: TickSpan?, beats: List<Beat>) {
            acted = true
            val now = forming
            dragon.attack?.let { finish(dragon, it, now) }
            val id = AttackId(nextAttack++)
            val steps = beats.mapIndexed { index, beat -> AttackStep(id, index, beat.kind, now + beat.after) }.frozen()
            val state = AttackState(id, dragon.id, kind, now, lasts?.let { now + it }, steps, generation)
            dragon.attack = state
            attacks[id] = state
            val started = state.build()
            bus.later(bus.attackStarted) { AttackEvent(now, started) }
            for (step in steps) dragon.pending += PendingStep(step, state)
        }

        override fun end() {
            val state = dragon.attack ?: return
            acted = true
            finish(dragon, state, forming)
        }

        override fun projectile(kind: ProjectileKind, step: StepKind, entity: Int, at: Vec3, velocity: Vec3) {
            acted = true
            val now = forming
            val state = ProjectileState(ProjectileId(nextProjectile++), entity, kind, generation)
            state.position = at + velocity
            state.velocity = velocity
            state.seen = now
            dragon.projectiles += state
            due(dragon, now) { it == step }?.let {
                dragon.pending.remove(it)
                state.attack = it.attack
                it.attack.projectiles += state
            }
            val appeared = state.build()
            bus.later(bus.projectileAppeared) { ProjectileEvent(now, appeared) }
        }

        override fun debuff(kind: DebuffKind, lasts: TickSpan?) {
            acted = true
            val now = forming
            debuffList.firstOrNull { it.kind == kind }?.let {
                debuffList.remove(it)
                bus.later(bus.debuffEnded) { DebuffEvent(now, it) }
            }
            val debuff = Debuff(kind, now, lasts?.let { Known.Value(now + it) } ?: Known.Unknown, dragon.attack?.let { Known.Value(it.build()) } ?: Known.Unknown)
            debuffList += debuff
            bus.later(bus.debuffApplied) { DebuffEvent(now, debuff) }
        }
    }

    private fun type(entity: Int): Known<DragonType> {
        val settled = dragons[entity]?.let { forming - it.born >= BAR_SETTLES } == true
        val names = (listOfNotNull(chatType) + tabTypes.keys + if (settled) barTypes.map { it.first } else emptyList()).distinct()
        if (names.size > 1 && dragons.size <= 1 && disagreed.add(names.toSet())) count(Unread.TypeDisagreed)
        if (dragons.size > 1 && dragons.keys.first() != entity) return Known.Unknown
        return names.firstOrNull()?.let { Known.Value(DragonType(it)) } ?: Known.Unknown
    }

    override fun tick() {
        val now = clock.tick
        last = now
        ticking = now
        altar.claim(said)
        said.clear()
        val placed = altar.filledEyes
        val removed = altar.emptiedEyes
        if (altar.known && altar.eyes == altar.needed) fullAt = now
        val wasFull = fullAt?.let { now - it <= MATCH } == true
        altar.settle()
        val summoned = altar.known && altar.eyes == 0 && wasFull && summonedAt == null
        if (summoned) {
            summonedAt = now
            fullAt = null
        }
        attacks.values.removeAll { it.ended?.let { at -> at < now } == true && it.projectiles.isEmpty() }
        settleDragons(now)
        val was = phase
        phase = standing(now, placed.size + removed.size > 0)
        events(was, summoned, placed, if (wasFull) emptyList() else removed, now)
        ticking = null
        generation.fold()
        bus.deliver()
    }

    private fun settleDragons(now: Tick) {
        val each = dragons.values.iterator()
        while (each.hasNext()) {
            val dragon = each.next()
            dragon.type = type(dragon.entity)
            health(dragon, now)
            val attack = dragon.attack
            if (attack != null) {
                for (step in attack.steps) {
                    if (step.tick <= now && attack.reached.add(step.index)) bus.later(bus.stepReached) { StepEvent(now, step) }
                }
                val ends = attack.planned
                val over = when {
                    ends != null -> now >= ends
                    attack.kind == AttackKind.Circling -> false
                    else -> dragon.movement !is Hover && now - attack.start > UNNAMED_GRACE
                }
                if (over) finish(dragon, attack, now)
            } else {
                val hovering = dragon.movement as? Hover
                if (hovering != null && now - hovering.startTick >= UNNAMED_AFTER) Scope(dragon).begin(UNNAMED, null, emptyList())
            }
            dragon.pending.removeAll { now - it.step.tick > MATCH }
            val killed = dragon.killed
            val announced = chatDespawnAt?.let { at -> now - at <= MATCH } == true && (dragons.size == 1 || killed)
            val missing = dragon.missingSince
            if (!killed && !announced && (missing == null || now - missing <= MATCH)) continue
            each.remove()
            dragon.attack?.let { finish(dragon, it, now) }
            if (killed || announced) {
                dead += dragon.entity
                if (dragons.isEmpty()) chatType = null
                chatDespawnAt = null
                despawnedAt = now
                val site = dragon.position
                deathSite = site
                bus.later(bus.despawned) { DespawnedEvent(now, dragon.view.get(), site) }
            }
        }
        for (debuff in debuffList.toList()) {
            val ends = (debuff.endTick as? Known.Value)?.value ?: continue
            if (now < ends) continue
            debuffList.remove(debuff)
            bus.later(bus.debuffEnded) { DebuffEvent(now, debuff) }
        }
    }

    private fun reading(dragon: Tracked, source: HealthSource, value: Long, now: Tick) {
        if (dragon.readings[source]?.first != value) dragon.readings[source] = value to now
    }

    /** @keep Across 28 fights the sidebar's exact `Dragon HP` changed every 10 ticks, the name tag's rounded value every 6, the
     * boss bar's fraction every 20 and the tab list's exact value every 40, so the freshest reading is the health, an exact one
     * first when two changed on the same tick. */
    private fun health(dragon: Tracked, now: Tick) {
        if (dragon.killed) return
        val max = dragon.health.max
        if (dragons.size == 1) sidebarHp?.let { reading(dragon, HealthSource.SIDEBAR, it, now) }
        val type = (dragon.type as? Known.Value)?.value?.name
        if (type != null) {
            tabTypes[type]?.let { reading(dragon, HealthSource.TAB, it, now) }
            barTypes.firstOrNull { it.first == type }?.second?.takeIf { now - dragon.born >= BAR_SETTLES && max > 0 }?.let { reading(dragon, HealthSource.BAR, (it * max).toLong(), now) }
        }
        val freshest = dragon.readings.entries.maxWithOrNull(compareBy<Map.Entry<HealthSource, Pair<Long, Tick>>> { it.value.second }.thenByDescending { it.key.ordinal }) ?: return
        val current = freshest.value.first
        if (current != dragon.health.current) {
            dragon.health = Health(current, max)
            dragon.healthAt = now
        }
    }

    private fun standing(now: Tick, eyesMoved: Boolean): Phase {
        if (dragons.isEmpty() && !announced && !altar.known && !inEnd) return Phase.Unknown
        if (dragons.isNotEmpty() || announced) {
            summonedAt = null
            return Phase.Fighting
        }
        if (altar.known) {
            checkEyes(now, eyesMoved)
            val site = deathSite ?: altar.beacon?.let { (x, y, z) -> Vec3(x + 0.5, y.toDouble(), z + 0.5) }
            return when {
                !altar.eggComplete && summonedAt == null -> Phase.Respawning(
                    despawnedAt?.let { Known.Value(it + EGG_AFTER_DESPAWN) } ?: chatEgg?.let { Known.Value(it) } ?: Known.Unknown,
                    Known.Value(altar.rebuilt),
                    site?.let { Known.Value(it) } ?: Known.Unknown,
                )
                summonedAt != null || !altar.towerStanding -> {
                    val spawns = summonedAt?.let { it + SPAWN_AFTER_SUMMON }
                        ?: now.takeIf { altar.towerCount > 0 }?.let { it + TickSpan(altar.towerCount * DRAIN_TICKS) }
                    Phase.Arriving(spawns?.let { Known.Value(it) } ?: Known.Unknown, Known.Value(altar.drained))
                }
                else -> {
                    despawnedAt = null
                    deathSite = null
                    Phase.Summoning(altar.eyes, altar.needed)
                }
            }
        }
        val eyes = tabEyes
        return when {
            tabDragon -> Phase.Fighting
            tabEgg -> Phase.Respawning(chatEgg?.let { Known.Value(it) } ?: Known.Unknown, Known.Unknown, Known.Unknown)
            eyes != null -> Phase.Summoning(eyes.first, eyes.second)
            else -> Phase.Unknown
        }
    }

    private var told: Pair<Int, Int>? = null

    private fun checkEyes(now: Tick, moved: Boolean) {
        if (moved) eyesChanged = now
        val tab = tabEyes ?: return
        val world = altar.eyes to altar.needed
        if (tab == world || now - eyesChanged < SETTLE || now - tabChanged < SETTLE || told == tab) return
        told = tab
        count(Unread.EyesDisagreed)
    }

    private fun events(was: Phase, summoned: Boolean, placed: List<PlacedEye>, removed: List<PlacedEye>, now: Tick) {
        if (altar.known && !summoned) {
            val eyes = altar.eyes
            val needed = altar.needed
            for (eye in placed) bus.later(bus.eyePlaced) { EyeEvent(now, eyes, needed, eye) }
            for (eye in removed) bus.later(bus.eyeRemoved) { EyeEvent(now, eyes, needed, eye) }
        }
        val phase = phase
        if (was is Phase.Unknown || was::class == phase::class) return
        when (phase) {
            is Phase.Arriving -> bus.later(bus.summoned) { SummonedEvent(now, phase.spawns) }
            is Phase.Respawning -> bus.later(bus.eggRespawning) { EggRespawningEvent(now, phase.egg) }
            is Phase.Summoning -> if (was is Phase.Respawning) bus.later(bus.eggSpawned) { EggSpawnedEvent(now) }
            else -> Unit
        }
    }

    override fun forget(area: BlockArea) = altar.forget(area)

    override fun self(name: String) {
        self = name
    }

    private fun placer(name: String): Known<Player> = when (name) {
        YOU -> self?.let { Known.Value(Player(it, self = true)) } ?: Known.Unknown
        else -> Known.Value(Player(name, self = name == self))
    }

    override fun worldChanged() {
        altar = Altar()
        dragons.clear()
        attacks.clear()
        debuffList.clear()
        dead.clear()
        disagreed.clear()
        throws.clear()
        bolts.clear()
        bus.drop()
        inEnd = false
        tabEyes = null
        tabDragon = false
        tabEgg = false
        tabTypes = emptyMap()
        barTypes = emptyList()
        sidebarHp = null
        chatType = null
        chatSpawnAt = null
        announced = false
        chatDespawnAt = null
        chatEgg = null
        summonedAt = null
        fullAt = null
        despawnedAt = null
        deathSite = null
        told = null
        phase = Phase.Unknown
        generation.fold()
    }

    private companion object {
        const val END = "The End"
        const val DRAGON = "minecraft:ender_dragon"
        const val LIGHTNING = "minecraft:lightning_bolt"
        val BLOCKS = setOf("minecraft:end_portal_frame", "minecraft:beacon")
        val ENTITIES = setOf(DRAGON, LIGHTNING, "minecraft:fireball", "minecraft:small_fireball", "minecraft:dragon_fireball")
        const val TICKS_PER_SECOND = 20.0

        val SPAWNED = Regex("""☠ The (.+) Dragon has spawned!""")
        val DESPAWNED = Regex("""☠ The (.+) Dragon has de-spawned\.""")
        val RESPAWNING = Regex("""The Dragon Egg is respawning in (\d+) seconds\.""")
        val PLACED = Regex("""» (.+) placed an? (.+?)! \((\d+)/(\d+)\)""")
        const val YOU = "You"
        const val EGG_SPAWNED = "✦ The Egg has Spawned!"
        val CALLOUT = Regex("""\[BOSS] (.+) Dragon: (.*)""")
        val EYES = Regex("""(\d+)/(\d+)""")
        val TAB_DRAGON = Regex("""(.+) Dragon ([\d,]+)❤""")
        val BAR_DRAGON = Regex("""(.+) Dragon""")
        val SIDEBAR_HP = Regex("""Dragon HP: ([\d,]+)❤""")
        val NAMETAG = Regex("""([\d.,]+[kMB]?)/([\d.,]+[kMB]?)$""")

        /** @keep After a dragon spawns the boss bar keeps the previous dragon's name and last health for up to 21 ticks, in 27 of
         * 28 spawns. */
        val BAR_SETTLES = TickSpan(25.0)

        val ONE = TickSpan(1.0)
        val DUE = TickSpan(5.0)

        /** @keep The dragon stops a tick or two after its callout, so an attack with no known length waits this long for the hover. */
        val UNNAMED_GRACE = TickSpan(10.0)

        val UNNAMED = AttackKind("Unnamed")
        val UNNAMED_AFTER = TickSpan(5.0)
        val MATCH = TickSpan(40.0)
        val SETTLE = TickSpan(60.0)
        val BOLTS = setOf(StepKind.LightningWindUp, StepKind.Lightning)

        /** @keep Across 28 fights a dead dragon's body stayed 98 or 99 ticks after the de-spawn line for its death animation, the
         * dragon spawned 168 to 170 ticks after the frames emptied, and the egg was whole 198 or 199 ticks after the de-spawn. */
        val SPAWN_AFTER_SUMMON = TickSpan(169.0)
        const val DRAIN_TICKS = 2.0
        val EGG_AFTER_DESPAWN = TickSpan(199.0)
    }
}
