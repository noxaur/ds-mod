package io.github.noxaur.dragen.core.feature

import io.github.noxaur.dragen.api.GameApi
import io.github.noxaur.dragen.api.Subscription
import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.api.dragon.DragonEvent
import io.github.noxaur.dragen.api.GameSystem
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.core.config.Bind
import io.github.noxaur.dragen.core.config.Canvas
import io.github.noxaur.dragen.core.config.Choice
import io.github.noxaur.dragen.core.config.Color
import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Fold
import io.github.noxaur.dragen.core.config.KeyBind
import io.github.noxaur.dragen.core.config.Number
import io.github.noxaur.dragen.core.config.Order
import io.github.noxaur.dragen.core.config.Pick
import io.github.noxaur.dragen.core.config.Rows
import io.github.noxaur.dragen.core.config.Setting
import io.github.noxaur.dragen.core.config.Slot
import io.github.noxaur.dragen.core.config.Span
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.config.Switch
import io.github.noxaur.dragen.core.container.SlotMark
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.ContainerState
import io.github.noxaur.dragen.core.game.EntityFilter
import io.github.noxaur.dragen.core.game.EntitySeen
import io.github.noxaur.dragen.core.game.FeatureEvent
import io.github.noxaur.dragen.core.game.FloatingText
import io.github.noxaur.dragen.core.game.GameEvent
import io.github.noxaur.dragen.core.game.Metrics
import io.github.noxaur.dragen.core.game.InfoRows
import io.github.noxaur.dragen.core.game.Item
import io.github.noxaur.dragen.core.game.LeftServer
import io.github.noxaur.dragen.core.game.ServerText
import io.github.noxaur.dragen.core.game.SystemMessage
import io.github.noxaur.dragen.core.game.WorldChanged
import io.github.noxaur.dragen.core.hud.HudBlock
import io.github.noxaur.dragen.core.hud.HudBuilder
import io.github.noxaur.dragen.core.hud.HudDock
import io.github.noxaur.dragen.core.hud.HudLook
import io.github.noxaur.dragen.core.player.PlayerData
import io.github.noxaur.dragen.core.text.Text
import io.github.noxaur.dragen.core.text.text
import io.github.noxaur.dragen.core.ui.Look
import io.github.noxaur.dragen.core.ui.Section
import io.github.noxaur.dragen.core.world.Mark
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer
import kotlin.reflect.KClass

interface HasFeature {
    val feature: Feature
}

fun interface Handler<in E : GameEvent> {
    fun handle(event: E, now: Long)
}

class Feature(
    config: DragenConfig,
    val id: String,
    val area: Area,
    val store: Store,
    description: String,
    default: Boolean = true,
    formerly: List<String> = emptyList(),
    internal val hud: ((now: Long) -> HudBlock?)? = null,
    internal val slots: ((now: Long) -> Map<Int, SlotMark>)? = null,
    internal val marks: ((now: Long) -> List<Mark>)? = null,
    name: String? = null,
    val activity: KClass<out Activity>? = null,
) {
    val title = name ?: id.split('-').joinToString(" ") { WORDS[it] ?: it.replaceFirstChar(Char::uppercase) }
    private val header = text { brand(title) }

    private val stored = config.stored(store)

    @PublishedApi
    internal val settings = Rows()

    // @keep The switch is saved under the id in camel case, as `protectorSpawnBeam`, the key its field always had
    val switch: Switch = Switch(id, title, description, slot(camel(id), default, serializer(), formerly).bind)

    val rows: List<Setting> get() = settings.rows

    var enabled: Boolean
        get() = switch.value && !switch.dimmed
        set(value) {
            switch.value = value
        }

    val on: Boolean get() = enabled && gate()

    val runs: Boolean get() = on && holds

    /** @keep A feature's gate is its area and its activity, and both must hold. */
    internal val holds: Boolean get() = inArea() && activity?.isInstance(api.activity) != false

    internal var gate: () -> Boolean = { true }

    private val byType = HashMap<Class<out GameEvent>, Handler<GameEvent>>()

    internal val handlers: Map<Class<out GameEvent>, Handler<GameEvent>> get() = byType
    internal lateinit var metrics: Metrics
    internal lateinit var tab: InfoRows

    internal lateinit var sidebar: InfoRows
    internal lateinit var inArea: () -> Boolean
    internal lateinit var container: ContainerState
    internal lateinit var messages: MutableList<Message>
    internal var hides = false

    internal var redrawn = false

    fun redraw() {
        redrawn = true
    }

    val worldNumber: Int get() = worlds()

    internal var worlds: () -> Int = { 0 }

    val areaName: String? get() = named()

    internal var named: () -> String? = { null }

    var state: Saved<*>? = null
        private set

    lateinit var player: PlayerData
        internal set

    inline fun <reified S : Any> saved(default: S) = saved(serializer<S>(), default, profiled = false)

    inline fun <reified S : Any> profiled(default: S) = saved(serializer<S>(), default, profiled = true)

    @PublishedApi
    internal fun <S : Any> saved(serializer: KSerializer<S>, default: S, profiled: Boolean): Saved<S> {
        check(state == null) { "$id already saves state" }
        return Saved(serializer, default, profiled).also { state = it }
    }

    var api: GameApi = GameSystem().api
        internal set

    private val listeners = ArrayList<(GameApi) -> Subscription>()
    private val listening = ArrayList<Subscription>()

    /** @keep A listener keeps the API scanning, so the mod opens it only while the feature runs and closes it when it stops. The API sends a tick's events before the mod's tick, so a listener also checks that its feature still runs. */
    inline fun <reified E : DragonEvent> listen(noinline handler: (E) -> Unit) = listen(E::class.java, handler)

    @PublishedApi
    internal fun <E : DragonEvent> listen(type: Class<E>, handler: (E) -> Unit) {
        listeners += { api -> api.dragon.on(type) { event -> if (runs) metrics.time(id) { handler(event) } } }
    }

    private var heldSince = NEVER
    private var heldBefore = 0L

    /** @keep How long the feature has run, measured at each tick, so a tracker's rate leaves out the time its gate was closed. */
    fun heldMillis(now: Long): Long = heldBefore + if (heldSince == NEVER) 0 else now - heldSince

    private var onStop: () -> Unit = {}

    /** @keep Runs at the first tick the feature stops running, as when its activity ends. */
    fun whenStopped(run: () -> Unit) {
        onStop = run
    }

    internal fun held(runs: Boolean, now: Long) {
        if (runs && heldSince == NEVER) heldSince = now
        if (!runs && heldSince != NEVER) {
            heldBefore += now - heldSince
            heldSince = NEVER
            onStop()
        }
        listenWhile(runs)
    }

    private fun listenWhile(runs: Boolean) {
        if (listeners.isEmpty() || runs == listening.isNotEmpty()) return
        if (runs) listeners.mapTo(listening) { it(api) }
        else {
            listening.forEach(Subscription::close)
            listening.clear()
        }
    }

    internal var worker: (work: () -> Unit) -> Unit = { it() }
    internal var handBack: (done: () -> Unit) -> Unit = { it() }

    fun <T> background(work: () -> T, done: (T) -> Unit) = worker {
        val result = try {
            Result.success(work())
        } catch (e: Exception) {
            Result.failure(e)
        }
        handBack {
            result.fold(done) { metrics.fail("$id.background", it as Exception) }
            redraw()
        }
    }

    private val inWorld = ArrayList<Scoped<*>>()
    private val inSession = ArrayList<Scoped<*>>()

    fun <S> world(initial: () -> S) = Scoped(initial).also { inWorld += it }

    fun <S> session(initial: () -> S) = Scoped(initial).also { inSession += it }

    internal fun forget(event: GameEvent) {
        if (event != WorldChanged && event != LeftServer) return
        for (scoped in inWorld) scoped.reset()
        if (event == LeftServer) for (scoped in inSession) scoped.reset()
    }

    inline fun <reified T> stored(key: String, default: T, vararg formerly: String) = slot(key, default, serializer<T>(), formerly.toList())

    @PublishedApi
    internal fun <T> slot(key: String, default: T, serializer: KSerializer<T>, formerly: List<String>): Slot<T> = stored.slot(key, default, serializer, formerly)

    inline fun <reified T> former(key: String): T? = former(key, serializer<T>())

    @PublishedApi
    internal fun <T> former(key: String, serializer: KSerializer<T>): T? = stored.former(key, serializer)

    fun switch(
        key: String, name: String, description: String, default: Boolean, dependsOn: Switch? = null, formerly: List<String> = emptyList(),
        under: List<Setting> = emptyList(), settings: (Rows.() -> Unit)? = null,
    ): Switch {
        this.settings.take(under)
        val rows: (Rows.() -> Unit)? = if (under.isEmpty()) settings else ({ for (row in under) row(row); settings?.invoke(this) })
        return this.settings.switch(slot(key, default, serializer(), formerly).bind, name, description, key, dependsOn, rows)
    }

    fun number(
        key: String, name: String, description: String, default: Float, range: ClosedFloatingPointRange<Float>, step: Float, unit: String = "",
        dependsOn: Switch? = null,
    ): Number = settings.number(stored(key, default).bind, name, description, range, step, unit, key, dependsOn)

    fun color(key: String, name: String, description: String, default: Int, dependsOn: Switch? = null, formerly: List<String> = emptyList()): Color =
        settings.color(slot(key, default, serializer(), formerly).bind, name, description, key, dependsOn)

    inline fun <reified E : Enum<E>> choice(key: String, name: String, description: String, default: E, dependsOn: Switch? = null, formerly: List<String> = emptyList()): Choice<E> =
        settings.choice(enumBind(key, default, formerly), name, description, enumList<E>(), key, dependsOn)

    inline fun <reified E : Enum<E>> pick(key: String, name: String, description: String, default: E, noinline look: (E) -> Look): Pick<E> =
        settings.pick(enumBind(key, default), name, description, enumList<E>(), key, look = look)

    @PublishedApi
    internal inline fun <reified E : Enum<E>> enumBind(key: String, default: E, formerly: List<String> = emptyList()): Bind<E> = slot(key, default, serializer<E>(), formerly).bind

    @PublishedApi
    internal inline fun <reified E : Enum<E>> enumList(): List<E> = enumValues<E>().toList()

    fun keys(
        key: String, name: String, description: String, default: Int, dependsOn: Switch? = null, clicks: Boolean = true, formerly: List<String> = emptyList(),
        refuses: (Int) -> Boolean = { false },
    ): KeyBind {
        val bind = slot(key, default, serializer(), formerly).bind
        return settings.keys(Bind(bind.field, bind.get) { if (!refuses(it)) bind.set(it) }.formerly(*formerly.toTypedArray()), name, description, key, dependsOn, clicks)
    }

    fun span(key: String, name: String, description: String, default: List<Section>, max: Int, ticks: List<Int> = emptyList()): Span =
        settings.span(stored(key, default).bind, name, description, max, ticks, key)

    inline fun <reified E : Enum<E>> order(key: String, name: String, description: String, default: List<E>): Order<E> =
        order(slot(key, default, serializer<List<E>>(), emptyList()), name, description, enumValues<E>().toList())

    @PublishedApi
    internal fun <T> order(slot: Slot<List<T>>, name: String, description: String, values: List<T>): Order<T> =
        settings.order(slot.bind, name, description, values, slot.key)

    fun fold(id: String, name: String, description: String, vararg rows: Setting): Fold {
        settings.take(rows.toList())
        return settings.fold(id, name, description) { for (row in rows) row(row) }
    }

    fun action(id: String, name: String, description: String, button: String, run: () -> Unit) = settings.action(id, name, description, button, run = run)

    fun preview(id: String, name: String, description: String, canvas: Canvas) = settings.preview(id, name, description, canvas)

    fun rows(declare: Rows.() -> Unit) = settings.declare()

    var entityFilters: List<EntityFilter> = emptyList()
        private set

    internal val heldEntities = LinkedHashMap<Int, EntitySeen>()

    val entities: Collection<EntitySeen> get() = heldEntities.values

    fun readEntities(vararg filters: EntityFilter) {
        check(entityFilters.isEmpty()) { "$id already reads entities" }
        entityFilters = filters.toList()
    }

    inline fun <reified E : FeatureEvent> on(handler: Handler<E>) = on(E::class.java, handler)

    @PublishedApi
    internal fun <E : FeatureEvent> on(type: Class<E>, handler: Handler<E>) = subscribe(type, handler)

    private fun <E : GameEvent> subscribe(type: Class<E>, handler: Handler<E>) {
        @Suppress("UNCHECKED_CAST")
        byType.merge(type, handler as Handler<GameEvent>) { first, then ->
            Handler { event, now ->
                first.handle(event, now)
                then.handle(event, now)
            }
        }
    }

    private class Line(val head: (String) -> Boolean, val read: (ServerText, Long) -> Boolean)

    private val lines = ArrayList<Line>()

    /** @keep A player's chat line starts with their name and can go on with anything, so a server line is told by its start */
    fun line(head: String, handler: (now: Long) -> Unit) = line({ it.startsWith(head) }, { it }) { _, now -> handler(now) }

    fun line(head: String, pattern: Regex, handler: (groups: MatchResult.Destructured, now: Long) -> Unit) =
        line({ it.startsWith(head) }, { pattern.matchEntire(it)?.destructured }, handler)

    fun line(head: Regex, pattern: Regex, handler: (groups: MatchResult.Destructured, now: Long) -> Unit) =
        line({ head.matchesAt(it, 0) }, { pattern.matchEntire(it)?.destructured }, handler)

    fun <T : Any> line(head: Regex, parse: (String) -> T?, handler: (T, now: Long) -> Unit) =
        line({ head.matchesAt(it, 0) }, parse, handler)

    fun line(head: Regex, handler: (text: ServerText, now: Long) -> Unit) = read({ head.matchesAt(it, 0) }) { text, now -> handler(text, now); true }

    private fun <T : Any> line(head: (String) -> Boolean, parse: (String) -> T?, handler: (T, Long) -> Unit) =
        read(head) { text, now -> parse(text.plain)?.also { handler(it, now) } != null }

    private fun read(head: (String) -> Boolean, read: (ServerText, Long) -> Boolean) {
        if (lines.isEmpty()) {
            subscribe(SystemMessage::class.java) { message, now ->
                val text = message.text.plain
                lines.firstOrNull { it.head(text) }?.let { if (!it.read(message.text, now)) unparsed(text) }
            }
        }
        lines += Line(head, read)
    }

    fun unparsed(sample: String) {
        metrics.count("$id.unparsed")
        metrics.onUnparsed?.invoke(id, sample)
    }

    fun hide() {
        hides = true
    }

    fun replace(text: Text) {
        replacement = text
    }

    internal var replacement: Text? = null

    fun notice(detail: Text) {
        messages += Notice(title, detail)
    }

    fun alert(title: Text, detail: Text) {
        messages += Alert(this.title, title, detail)
    }

    fun voice(speaker: String, line: String, at: Vec3) {
        messages += Voice(id, speaker, line, at)
    }

    var placement: Choice<HudDock>? = null
        private set

    fun placement(key: String, description: String): Choice<HudDock> =
        choice(key, "Placement", description, HudDock.FREE).also { check(placement == null) { "$id already offers a placement" }; placement = it }

    val hasHud = hud != null

    fun block(
        headed: Boolean = true,
        look: HudLook = HudLook.PLATE,
        dock: HudDock = HudDock.FREE,
        icon: Item? = null,
        rows: HudBuilder.() -> Unit,
    ) = HudBlock(if (headed) header else text {}, HudBuilder().apply(rows).rows, look, dock, icon)

    private companion object {
        const val NEVER = Long.MIN_VALUE
        val WORDS = mapOf("hud" to "HUD", "ui" to "UI", "dragsim" to "DragSim", "skyblock" to "SkyBlock", "hotd" to "HOTD", "afk" to "AFK")
    }
}

internal fun camel(id: String) = id.split('-').withIndex().joinToString("") { (i, word) -> if (i == 0) word else word.replaceFirstChar(Char::uppercase) }
