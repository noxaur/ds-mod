package io.github.noxaur.dragen.core.feature

import io.github.noxaur.dragen.api.GameApi
import io.github.noxaur.dragen.api.GameSystem
import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.core.capture.Feeds
import io.github.noxaur.dragen.core.catalog.Catalog
import io.github.noxaur.dragen.core.config.SettingsTree
import io.github.noxaur.dragen.core.container.SlotMark
import io.github.noxaur.dragen.core.contribute.Places
import io.github.noxaur.dragen.core.feature.general.dragen.dragsimonly.DragSimOnly
import io.github.noxaur.dragen.core.game.ActionBar
import io.github.noxaur.dragen.core.game.Boss
import io.github.noxaur.dragen.core.game.BossKind
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.ContainerOpened
import io.github.noxaur.dragen.core.game.ContainerState
import io.github.noxaur.dragen.core.game.EntityDied
import io.github.noxaur.dragen.core.game.EntityFilter
import io.github.noxaur.dragen.core.game.EntityTable
import io.github.noxaur.dragen.core.game.EntityGone
import io.github.noxaur.dragen.core.game.EntityRenamed
import io.github.noxaur.dragen.core.game.EntitySeen
import io.github.noxaur.dragen.core.game.GameEvent
import io.github.noxaur.dragen.core.game.InfoRows
import io.github.noxaur.dragen.core.game.Hit
import io.github.noxaur.dragen.core.game.Killed
import io.github.noxaur.dragen.core.game.Metrics
import io.github.noxaur.dragen.core.game.OwnKills
import io.github.noxaur.dragen.core.game.Sidebar
import io.github.noxaur.dragen.core.game.SystemMessage
import io.github.noxaur.dragen.core.game.SidebarState
import io.github.noxaur.dragen.core.game.SlotChanged
import io.github.noxaur.dragen.core.game.ServerTime
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.core.game.TabState
import io.github.noxaur.dragen.core.game.LeftServer
import io.github.noxaur.dragen.core.game.WorldChanged
import io.github.noxaur.dragen.core.game.view
import io.github.noxaur.dragen.core.hud.HudBlock
import io.github.noxaur.dragen.core.player.PlayerData
import io.github.noxaur.dragen.core.text.Text
import io.github.noxaur.dragen.core.text.text
import io.github.noxaur.dragen.core.world.Mark
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.Executors

@Serializable
data class Hidden(val told: Set<String> = emptySet())

class Game(
    private val features: List<Feature>,
    val metrics: Metrics = Metrics(),
    private val worker: Executor = BACKGROUND,
    readCatalog: () -> Catalog = Catalog::bundled,
    private val reached: (() -> Boolean)? = null,
    private val connected: () -> Boolean = { true },
) {
    private val dragSimOnly = features.firstOrNull { it.id == DragSimOnly.ID }

    val active: Boolean get() = connected() || dragSimOnly?.enabled != true

    /** @keep Read apart from `connected`, which the debug build forces open for testing features, so that switch never sends another server's game data to the review queue. */
    val onDragSim: Boolean get() = reached?.invoke() ?: connected()

    class Readout(val feature: Feature) {
        internal val metric = "${feature.id}.hud"
        internal val slotsMetric = "${feature.id}.slots"
        internal val marksMetric = "${feature.id}.marks"
        var hud: HudBlock? = null
            internal set
        var slots: Map<Int, SlotMark> = emptyMap()
            internal set
        var marks: List<Mark> = emptyList()
            internal set

        var version = 0
            internal set
        internal var stale = true
        internal var on = false
        internal var live = false
        internal var sharedSeen = 0
        internal var refreshedAt = 0L

        internal var missedLeave = false
    }

    val readouts = features.map(::Readout)

    internal var wall = 0L

    /** @keep The API's clock reads the time of the latest post or tick, so a test's times are the clock's. */
    val system = GameSystem({ mobs -> catalog.slayers[mobs]?.boss }) { wall }

    val feeds = Feeds(system) { wall }

    val api: GameApi get() = system.api

    private val finished = ConcurrentLinkedQueue<() -> Unit>()

    var catalog = Catalog.EMPTY
        private set

    var catalogLoaded = false
        private set

    var tap: ((time: Long, event: GameEvent) -> Unit)? = null

    private val tab = TabState()

    val tabPlayers get() = tab.players

    val area: String? get() = tab.info("Area")

    val places = Saved(Places.serializer(), Places())
    private var lastTab: TabList? = null

    val hidden = Saved(Hidden.serializer(), Hidden())

    val sidebar = SidebarState()
    private var lastSidebar: Sidebar? = null

    fun isIn(area: Area) = area.holds(tab, sidebar)

    val messages = ArrayList<Message>()

    val container = ContainerState()

    val player = PlayerData(container, metrics)

    private var worlds = 0

    private var sharedChanges = 0
    private var activity: Activity? = null
    private val everyone = IntArray(features.size) { it }
    private val hearing = HashMap<Class<out GameEvent>, IntArray>()

    private val kills = OwnKills()

    private val held = EntityTable()
    private val readers = features.filter { it.entityFilters.isNotEmpty() }.also { check(it.size <= Long.SIZE_BITS) }
    private var reading = 0L
    private var bosses = false
    private var filters = emptyList<EntityFilter>()

    init {
        features.forEach {
            it.metrics = metrics
            it.tab = InfoRows(tab::info)
            it.sidebar = InfoRows(sidebar::info)
            it.inArea = { it.area.holds(tab, sidebar) }
            it.named = { Area.named(tab, sidebar) }
            it.container = container
            it.player = player
            it.state?.takeIf { state -> state.profiled }?.let { state -> player.slice(it.id, state) }
            it.messages = messages
            if (it !== dragSimOnly) it.gate = { active }
            it.worlds = { worlds }
            it.worker = { work -> worker.execute(work) }
            it.handBack = { done -> finished.add(done) }
            it.api = api
        }
        worker.execute {
            val read = try {
                Result.success(readCatalog())
            } catch (e: Exception) {
                Result.failure(e)
            }
            finished.add {
                read.fold({ loaded ->
                    catalog = loaded
                    catalogLoaded = true
                    for (skipped in loaded.skipped) metrics.fail("catalog", skipped)
                }) { metrics.fail("catalog", it as Exception) }
            }
        }
    }

    fun wants(type: Class<out GameEvent>) =
        tap != null || type in API_READS || active && (player.wants(type) ||features.any { it.enabled && (type == TabList::class.java || type == Sidebar::class.java || type in it.handlers) })

    fun reaches(type: Class<out GameEvent>) = active && features.any { it.enabled && type in it.handlers && it.holds }

    fun entityFilters(): List<EntityFilter> {
        val all = tap != null
        val on = all || active
        var mask = 0L
        for (i in readers.indices) if (all || on && readers[i].enabled) mask = mask or (1L shl i)
        val api = system.feed.wantsSlayerBosses
        if (mask != reading || api != bosses) {
            reading = mask
            bosses = api
            filters = (readers.filterIndexed { i, _ -> mask and (1L shl i) != 0L }.flatMap { it.entityFilters } + if (api) API_ENTITIES else emptyList()).distinct()
        }
        return filters
    }

    var replaced: Text? = null
        private set

    fun post(time: Long, event: GameEvent): Boolean {
        wall = time
        sync(time)
        return deliver(time, event)
    }

    /** @keep A server chat line reaches the API before any feature hears it, and is made into a message only when one listens. */
    fun chat(time: Long, line: String, message: () -> SystemMessage): Boolean {
        wall = time
        feeds.chat(line)
        return !wants(SystemMessage::class.java) || post(time, message())
    }

    fun post(time: Long, events: List<GameEvent>) {
        wall = time
        sync(time)
        for (event in events) deliver(time, event)
    }

    private fun deliver(time: Long, event: GameEvent, tapped: Boolean = true): Boolean {
        if (tapped) tap?.invoke(time, event)
        var shown = true
        replaced = null
        val entity = held.apply(event)
        val killed = kills.read(time, event)
        for (death in killed) feeds.kill(death.name.plain)
        if (event is EntitySeen && Boss.parse(event)?.kind == BossKind.SLAYER) feeds.slayerBoss(event.name.plain)
        val shared = when (event) {
            is TabList -> true.also {
                lastTab = event
                metrics.time("tab-list") {
                    tab.update(event.rows)
                    places.value = places.value.with(tab, sidebar)
                }
            }
            is Sidebar -> true.also {
                lastSidebar = event
                metrics.time("sidebar") {
                    sidebar.update(event)
                    places.value = places.value.with(tab, sidebar)
                }
            }
            is ContainerOpened -> true.also {
                metrics.time("container") { container.opened(event) }
                feeds.container(event.title?.plain)
            }
            is SlotChanged -> true.also { metrics.time("container") { container.changed(event) } }
            is ServerTime -> true.also { feeds.time(event.gameTime) }
            is Hit -> false.also { feeds.hit(event.entity) }
            WorldChanged, LeftServer -> true.also {
                worlds++
                lastTab = null
                lastSidebar = null
                tab.update(emptyList())
                sidebar.update(Sidebar())
                held.clear()
                kills.clear()
                for (feature in readers) feature.heldEntities.clear()
            }
            else -> false
        }
        val switched = active && player.fold(time, event)
        if (shared || switched) sharedChanges++
        val all = entity || event == WorldChanged || event == LeftServer
        val listeners = if (all) everyone else hearing.getOrPut(event.javaClass) { features.indices.filter { event.javaClass in features[it].handlers }.toIntArray() }
        for (i in listeners) {
            val feature = features[i]
            if (!readouts[i].on) {
                if (event == LeftServer) readouts[i].missedLeave = true
                continue
            }
            val reaches = event is TabList || event is Sidebar || event is WorldChanged || event is LeftServer || feature.holds
            val heard = if (entity) feature.entityFilters.view(held.before, held.after, event) ?: continue else event
            val handler = if (reaches) feature.handlers[heard.javaClass] else null
            feature.forget(heard)
            if (handler != null) metrics.time(feature.id) { handler.handle(heard, time) }
            when (heard) {
                is EntitySeen -> feature.heldEntities[heard.id] = heard
                is EntityRenamed -> feature.heldEntities[heard.id] = checkNotNull(held.after) { "a renamed entity is held after the rename" }
                is EntityGone -> feature.heldEntities.remove(heard.id)
                else -> Unit
            }
            if (handler != null || entity) readouts[i].stale = true
            feature.replacement?.let {
                feature.replacement = null
                replaced = it
            }
            if (feature.hides) {
                feature.hides = false
                shown = false
                if (feature.id !in hidden.value.told) tellHidden(feature)
            }
        }
        if (event == WorldChanged || event == LeftServer) feeds.clear()
        val kept = replaced
        for (death in killed) deliver(time, Killed(death.name), tapped = false)
        replaced = kept
        return shown
    }

    private fun tellHidden(feature: Feature) {
        hidden.value = Hidden(hidden.value.told + feature.id)
        if (!feature.switch.default) return
        val section = SettingsTree.home(feature.switch) ?: return
        messages += Notice(feature.title, text { body("Hid a message from the server. Turn off "); value(feature.title); body(" under ${section.name} in /dragen to see them.") })
    }

    /** @keep The server resends the tab list and the sidebar only when a row changes. */
    private fun sync(time: Long) {
        val active = active
        for (readout in readouts) {
            val feature = readout.feature
            val on = (active || feature === dragSimOnly) && feature.enabled
            if (readout.on == on) continue
            readout.on = on
            val missed = if (on) listOfNotNull(LeftServer.takeIf { readout.missedLeave }, lastTab, lastSidebar) else listOf(WorldChanged)
            readout.missedLeave = false
            for (event in missed) {
                feature.forget(event)
                feature.handlers[event.javaClass]?.let { metrics.time(feature.id) { it.handle(event, time) } }
            }
            if (!on) feature.heldEntities.clear() else if (feature.entityFilters.isNotEmpty()) for (seen in held.values) {
                if (feature.entityFilters.none { it.matches(seen) }) continue
                feature.handlers[EntitySeen::class.java]?.let { metrics.time(feature.id) { it.handle(seen, time) } }
                feature.heldEntities[seen.id] = seen
            }
        }
    }

    fun tick(time: Long) {
        wall = time
        while (true) finished.poll()?.invoke() ?: break
        sync(time)
        // @keep An activity can end on its clock with no event, and a feature gated on it must close on that tick.
        val now = api.activity
        if (now != activity) {
            activity = now
            sharedChanges++
        }
        for (readout in readouts) {
            val feature = readout.feature
            val enabled = readout.on
            feature.held(enabled && feature.holds, time)
            if (!readout.live && !readout.stale && readout.sharedSeen == sharedChanges && !feature.redrawn && enabled && time - readout.refreshedAt in 0 until REFRESH_MILLIS) continue
            readout.stale = !enabled
            readout.sharedSeen = sharedChanges
            feature.redrawn = false
            readout.refreshedAt = time
            var hud: HudBlock? = null
            var slots = emptyMap<Int, SlotMark>()
            var marks = emptyList<Mark>()
            val reads = system.reads
            if (enabled && feature.holds) {
                metrics.time(readout.metric) { hud = feature.hud?.invoke(time) }
                metrics.time(readout.slotsMetric) { slots = feature.slots?.invoke(time) ?: emptyMap() }
                metrics.time(readout.marksMetric) { marks = feature.marks?.invoke(time) ?: emptyList() }
            }
            // @keep A readout that read the API shows state that can change on any tick, so it is rebuilt every tick until it stops reading.
            readout.live = system.reads != reads
            if (hud == readout.hud && slots == readout.slots && marks == readout.marks) continue
            readout.hud = hud
            readout.slots = slots
            readout.marks = marks
            readout.version++
        }
    }

    internal companion object {
        const val REFRESH_MILLIS = 250L

        /** @keep The API reads which slayer boss the player's quest spawned from the name over it, and only while that boss is due. */
        private val API_ENTITIES = listOf(Boss.SLAYERS)

        /** @keep What the API reads to tell the clock and the activity, wanted whether or not a feature listens. */
        private val API_READS = setOf(ServerTime::class.java, ContainerOpened::class.java, EntityDied::class.java, ActionBar::class.java, Hit::class.java)

        private val BACKGROUND: Executor = Executors.newSingleThreadExecutor { Thread(it, "dragen-background").apply { isDaemon = true } }
    }
}
