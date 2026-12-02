package io.github.noxaur.dragen.core.feature

import io.github.noxaur.dragen.harness.unjournaled
import io.github.noxaur.dragen.harness.encode
import io.github.noxaur.dragen.core.capture.Captured
import io.github.noxaur.dragen.harness.readCapture
import io.github.noxaur.dragen.harness.chat
import io.github.noxaur.dragen.harness.Harness
import io.github.noxaur.dragen.harness.lines
import io.github.noxaur.dragen.harness.text
import io.github.noxaur.dragen.core.config.SettingsTree
import io.github.noxaur.dragen.core.container.SlotMark
import io.github.noxaur.dragen.core.game.ActionBar
import io.github.noxaur.dragen.core.game.BlockBroken
import io.github.noxaur.dragen.core.game.Breaker
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.ContainerOpened
import io.github.noxaur.dragen.core.game.ContainerState
import io.github.noxaur.dragen.core.game.EntityTable
import io.github.noxaur.dragen.core.game.EntityDied
import io.github.noxaur.dragen.core.game.FloatingText
import io.github.noxaur.dragen.core.game.GameEvent
import io.github.noxaur.dragen.core.game.HeadPlaced
import io.github.noxaur.dragen.core.game.Hit
import io.github.noxaur.dragen.core.game.EntityGone
import io.github.noxaur.dragen.core.game.EntityRenamed
import io.github.noxaur.dragen.core.game.EntitySeen
import io.github.noxaur.dragen.core.game.FrameRate
import io.github.noxaur.dragen.core.game.PingMeasured
import io.github.noxaur.dragen.core.game.ServerTime
import io.github.noxaur.dragen.core.game.Item
import io.github.noxaur.dragen.core.game.Killed
import io.github.noxaur.dragen.core.game.Sidebar
import io.github.noxaur.dragen.core.game.SlotChanged
import io.github.noxaur.dragen.core.game.SlotClicked
import io.github.noxaur.dragen.core.game.SystemMessage
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.core.game.LeftServer
import io.github.noxaur.dragen.core.game.WorldChanged
import io.github.noxaur.dragen.core.world.Mark
import io.github.noxaur.dragen.core.world.EntityBeam
import io.github.noxaur.dragen.core.world.Tracer
import io.github.noxaur.dragen.core.world.Waypoint
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.nio.file.Path
import kotlin.io.path.readLines
import java.util.SortedMap
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.intOrNull
import io.github.noxaur.dragen.core.capture.eventTypes
import kotlinx.serialization.json.Json
import io.github.noxaur.dragen.debug.capture.handTo
import io.github.noxaur.dragen.debug.capture.expandJournal
import io.github.noxaur.dragen.core.capture.readJournal
import io.github.noxaur.dragen.core.capture.Observation
import io.github.noxaur.dragen.core.capture.Journal
import io.github.noxaur.dragen.core.capture.journalLine
import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.core.feature.end.trackers.zealottracker.ZealotDrops
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.path.createTempFile
import java.util.Locale
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

private const val JOINED = Int.MIN_VALUE + 1

class FeatureReplayTest {
    private val root = Path.of("src/test/resources/features")

    /** @keep `before` counts the events of its tick that the fixture holds above the record, which is the order the game handed them in. */
    private class Fed(val time: Long, val observation: Observation, val before: Int)

    private fun journal(fixture: Path): SortedMap<Int, List<Fed>> {
        val events = HashMap<Int, Int>()
        return expandJournal(fixture.readLines().asSequence().filter(String::isNotBlank)).mapNotNull { line ->
            val json = Json.parseToJsonElement(line).jsonObject
            val tick = json["tick"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            if (json.getValue("type").jsonPrimitive.content in eventTypes) events.merge(tick, 1, Int::plus)
            val observation = readJournal(json) as? Observation ?: return@mapNotNull null
            tick to Fed(json.getValue("t").jsonPrimitive.long, observation, events[tick] ?: 0)
        }.groupBy({ it.first }, { it.second }).toSortedMap()
    }

    /** @keep The journal of the ticks after the event before `events` through their last, so a replay cut in two hands each tick to the API once. */
    private fun SortedMap<Int, List<Fed>>.during(events: List<Captured>, after: Int? = null): SortedMap<Int, List<Fed>> {
        val ticks = events.mapNotNull { it.tick }.filter { it > JOINED }
        val last = ticks.maxOrNull() ?: return sortedMapOf()
        return subMap((after ?: Int.MIN_VALUE) + 1, last + 1)
    }

    private fun play(
        game: Game,
        events: List<Captured>,
        posted: (time: Long, event: GameEvent, kept: Boolean) -> Unit = { _, _, _ -> },
        ticked: (time: Long) -> Unit = {},
        fed: SortedMap<Int, List<Fed>> = sortedMapOf(),
    ) {
        if (fed.isNotEmpty()) {
            val byTick = events.groupBy { it.tick ?: Int.MIN_VALUE }
            val window = events.firstOrNull { it.tick == null || it.tick > JOINED }?.time ?: Long.MIN_VALUE
            var time = minOf(events.firstOrNull()?.time ?: Long.MAX_VALUE, fed.values.first().first().time)
            // @keep Posting an event hands the API what the game made of it, such as a kill, and the journal holds that record too, so it is handed only when posting did not make it again
            val made = ArrayList<String>()
            var handing = false
            val outer = game.feeds.journal
            game.feeds.journal = Journal { at, record ->
                if (!handing && record is Observation) made += journalLine(0, record, 0)
                outer?.record(at, record)
            }
            fun hand(record: Fed) {
                if (made.remove(journalLine(0, record.observation, 0))) return
                time = maxOf(time, record.time)
                game.wall = time
                handing = true
                record.observation.handTo(game.feeds)
                handing = false
            }
            for (tick in (byTick.keys + fed.keys).toSortedSet()) {
                val records = ArrayDeque(fed[tick].orEmpty())
                for ((index, captured) in byTick[tick].orEmpty().withIndex()) {
                    while (records.firstOrNull()?.let { it.before <= index } == true) hand(records.removeFirst())
                    posted(captured.time, captured.event, game.post(captured.time, captured.event))
                    time = captured.time
                }
                records.forEach(::hand)
                made.clear()
                game.tick(time)
                // @keep A journal starts at the last change of world before the window, and what a feature said or showed before the window is not the fixture's
                if (time < window && byTick[tick] == null) game.messages.clear() else ticked(time)
            }
            game.feeds.journal = outer
            return
        }
        if (events.none { it.tick != null }) {
            for ((time, event) in events) {
                posted(time, event, game.unjournaled(time, event))
                game.tick(time)
                ticked(time)
            }
            return
        }
        var index = 0
        while (index < events.size) {
            val tick = events[index].tick
            var time = events[index].time
            while (index < events.size && events[index].tick == tick) {
                val captured = events[index]
                posted(captured.time, captured.event, game.unjournaled(captured.time, captured.event))
                time = captured.time
                index++
            }
            game.tick(time)
            ticked(time)
        }
    }

    private fun ciTree() = SettingsTree(mac = false)

    private val owners = ciTree().owners.associate { it.feature.id to it::class }

    private fun fresh(id: String) = object : Harness(alone = owners.getValue(id)) {}.also { it.readout().feature.enabled = true }

    private fun eachFixture(feature: Feature, body: (fixture: Path, session: Harness) -> Unit) {
        for (fixture in fixtures(feature)) body(fixture, fresh(feature.id))
    }

    private fun fixtures(feature: Feature): List<Path> {
        val dir = root.resolve(feature.id)
        val own = if (dir.isDirectory()) dir.listDirectoryEntries("*.jsonl") else emptyList()
        val shared = if (dir.isDirectory()) dir.listDirectoryEntries("*.txt").filter { !it.resolveSibling(it.nameWithoutExtension + ".jsonl").exists() }.map { transcript ->
            root.resolve("shared/${transcript.nameWithoutExtension}.jsonl").also { assertTrue(it.exists(), "$transcript has no fixture beside it or at $it.") }
        } else emptyList()
        val fixtures = (own + shared).sortedBy { it.fileName }
        if (fixtures.isNotEmpty()) return fixtures
        assertTrue(
            feature.handlers.isEmpty() && !feature.hasHud,
            "${feature.id} has no fixture. Put an excerpt of a capture at $dir/<name>.jsonl.",
        )
        val owner = ciTree().owners.single { it.feature.id == feature.id }
        val gameTest = Path.of("src/gametest/kotlin/io/github/noxaur/dragen/gametest/${owner.javaClass.simpleName}Test.kt")
        assertTrue(gameTest.exists(), "${feature.id} reads nothing from the server, so it needs a game test at $gameTest.")
        return fixtures
    }

    private fun events(feature: Feature, fixture: Path): List<Captured> {
        val events = readCapture(fixture)
        val start = events.first().time
        val row = feature.area.key?.let { "$it: ${feature.area.value}" }?.takeIf { events.none { it.event is TabList } }
        val line = feature.area.place?.let { "⏣ $it" }?.takeIf { events.none { it.event is Sidebar } }
        return listOfNotNull(row?.let { Captured(start, TabList(lines(it))) }, line?.let { Captured(start, Sidebar(lines = lines(it))) }) + events
    }

    private fun name(item: Item) = item.name?.plain?.ifBlank { null } ?: item.id

    private fun describe(event: GameEvent, previous: MutableSet<String>) = when (event) {
        is SystemMessage -> event.text.plain
        WorldChanged -> "(the world changed)"
        LeftServer -> "(left the server)"
        is TabList -> {
            val info = event.rows.map { it.plain.trim() }.filter { ": " in it }.toSet()
            val changed = (info - previous).ifEmpty { setOf("no info row changed") }
            previous.clear()
            previous += info
            "(tab list) " + changed.joinToString("; ")
        }
        is Sidebar -> "(sidebar) " + event.lines.map { it.plain.trim() }.filter { it.isNotEmpty() }.joinToString("; ")
        is ContainerOpened -> "(opened ${event.title?.let { "\"${it.plain}\"" } ?: "your inventory"}, ${event.size} slots)"
        is HeadPlaced -> "(head placed) at ${event.x}, ${event.y}, ${event.z}"
        is ActionBar -> "(action bar) ${event.text.plain}"
        is EntityDied -> "(died) ${event.name.plain}"
        is Killed -> "(you killed) ${event.name.plain}"
        is EntitySeen -> "(seen) ${event.id} ${event.entity} ${event.name.plain}" + (event.head?.let { " wearing ${name(it)}" } ?: "")
        is EntityRenamed -> "(renamed) ${event.id} ${event.name.plain}"
        is EntityGone -> "(gone) ${event.id}"
        is FloatingText -> "(floating) ${event.text.plain.replace("\n", " / ")}"
        is Hit -> "(you hit) ${event.entity}"
        is ServerTime -> "(server time) tick ${event.gameTime}"
        is PingMeasured -> "(ping) ${event.millis} ms"
        is FrameRate -> "(frame rate) ${event.fps} fps"
        is SlotChanged -> "(slot ${event.slot}) " + (event.item?.let { "${it.count} x ${name(it)}" } ?: "emptied")
        is SlotClicked -> "(you clicked slot ${event.slot})"
        is BlockBroken -> "(broken) ${event.block} at ${event.x}, ${event.y}, ${event.z} " + when (event.by) {
            Breaker.PLAYER -> "by you"
            Breaker.WITH_PLAYER -> "with your break"
            Breaker.OTHER -> "by someone else"
        }
    }

    private inner class Transcript(private val session: Harness, private val start: Long) {
        val text = StringBuilder()
        private val game = session.game
        private var shown = emptyList<String>()
        private var marked = emptyMap<Int, SlotMark>()
        private var drawn = emptyList<Mark>()
        private val infoRows = HashSet<String>()
        private var running = false

        fun play(events: List<Captured>, fed: SortedMap<Int, List<Fed>>) = play(game, events, posted = ::posted, ticked = { readout() }, fed = fed)

        private fun posted(time: Long, event: GameEvent, kept: Boolean) = with(text) {
            appendLine("+%6.1fs > %s".format(Locale.ROOT, (time - start) / 1000.0, describe(event, infoRows)))
            if (!kept) appendLine(if (event is FloatingText) "             (hidden)" else "             (hidden from chat)")
            game.replaced?.let { appendLine("             (shown as) ${it.plain}") }
            said()
        }

        private fun said() = with(text) {
            for (message in game.messages) {
                when (message) {
                    is Notice -> appendLine("             (chat) ${message.feature} | ${message.detail.plain}")
                    is Alert -> appendLine("             (title) ${message.title.plain}, (chat) ${message.feature} | ${message.detail.plain}")
                    is Voice -> appendLine("             (voice) ${message.feature} | ${message.speaker} ${message.line}")
                }
            }
            game.messages.clear()
        }

        fun readout() = with(text) {
            said()
            // @keep A feature gated on the player's activity may show nothing while it runs, so its transcript says when it turns on and off
            val feature = session.readout().feature
            if (feature.activity != null && feature.runs != running) {
                running = feature.runs
                appendLine("             (turned ${if (running) "on" else "off"})")
            }
            val lines = session.readout().hud?.let { block -> listOfNotNull(block.header.plain.ifEmpty { null }, block.icon?.let { "  (icon) ${name(it)}" }) + block.rows.map { "  " + it.text.plain } }
                ?: emptyList()
            if (lines != shown) {
                shown = lines
                lines.ifEmpty { listOf("(nothing)") }.forEach { appendLine("             $it") }
            }
            val marks = session.readout().slots
            if (marks != marked) {
                for (slot in marked.keys.sorted()) if (marks[slot] != marked[slot]) appendLine("             - slot $slot")
                for (slot in marks.keys.sorted()) {
                    val mark = marks.getValue(slot)
                    if (mark == marked[slot]) continue
                    val item = name(game.container.slots[slot]!!)
                    val cooldown = mark.cooldown
                    if (cooldown != null) {
                        appendLine("             + slot $slot: cooldown until +%.1fs on %s".format(Locale.ROOT, (cooldown.end - start) / 1000.0, item))
                        continue
                    }
                    val shape = if (mark.rarity) "rarity" else if (mark.outline) "outline" else if (mark.dim) "dim" else if (mark.label != null) "label" else "fill"
                    val label = mark.label?.let { " \"${it.plain}\"" } ?: mark.count?.let { " x$it" } ?: ""
                    appendLine("             + slot $slot: ${mark.role} $shape$label on $item")
                }
                marked = marks
            }
            val inWorld = session.readout().marks
            if (inWorld != drawn) {
                drawn = inWorld
                if (inWorld.isEmpty()) appendLine("             (no marks in the world)")
                for (mark in inWorld) {
                    appendLine(
                        "             (in the world) " + when (mark) {
                            is Waypoint -> "${mark.role} beam \"${mark.label}\" at ${mark.at.x}, ${mark.at.y}, ${mark.at.z}"
                            is EntityBeam -> "${mark.role} beam \"${mark.label}\" on entity ${mark.entity}"
                            is Tracer -> "${mark.role} tracer to entity ${mark.entity}"
                            else -> mark.toString()
                        },
                    )
                }
            }
        }

        fun saved() = with(text) {
            val feature = session.readout().feature
            feature.state?.let { appendLine((if (it.profiled) "saved for the profile ${feature.id}" else "saved ${feature.id}.json") + " = ${it.encode()}") }
            if (game.hidden.value.told.isNotEmpty()) appendLine("saved hidden.json = ${game.hidden.encode()}")
        }
    }

    @TestFactory
    fun `every feature shows what its transcript says`(): List<DynamicTest> = ciTree().features.map { feature ->
        dynamicTest(feature.id) {
            val written = ArrayList<Path>()
            eachFixture(feature) { fixture, session ->
                val game = session.game
                val events = events(feature, fixture)
                val recorded = Transcript(session, events.first().time)
                recorded.play(events, journal(fixture))
                val metrics = game.metrics.snapshot()
                assertEquals(emptyMap(), metrics.failures, "${feature.id} threw while replaying $fixture")
                metrics.counters.toSortedMap().forEach { (name, count) -> recorded.text.appendLine("$name = $count") }
                recorded.saved()
                val transcript = recorded.text.toString()

                val expected = root.resolve("${feature.id}/${fixture.nameWithoutExtension}.txt")
                if (!expected.exists() || expected.readText().isEmpty()) {
                    expected.writeText(transcript)
                    written.add(expected)
                    return@eachFixture
                }
                assertEquals(
                    expected.readText(),
                    transcript,
                    "${feature.id} no longer matches $expected. If the new readout is right, delete that file and run again.",
                )
            }
            if (written.isNotEmpty()) fail("Wrote $written. Read each one, and keep it only if it shows what the player should see.")
        }
    }

    private fun recorded(session: Harness, start: Long, events: List<Captured>, saved: Boolean, fed: SortedMap<Int, List<Fed>>): String {
        session.game.messages.clear()
        return Transcript(session, start).apply {
            play(events, fed)
            if (!saved) return@apply
            saved()
            // @keep Every profile's state, as the edge writes it, because the line above shows only the profile the player is on
            if (session.readout().feature.state?.profiled == true) text.appendLine("saved players = " + session.game.player.run { unwritten(); takeChanges()?.invoke() })
        }.text.toString()
    }

    private fun sentOnJoin(before: List<Captured>): List<Captured> {
        val entities = EntityTable()
        val container = ContainerState()
        var tab: TabList? = null
        var sidebar: Sidebar? = null
        for ((_, event) in before) {
            entities.apply(event)
            when (event) {
                is TabList -> tab = event
                is Sidebar -> sidebar = event
                is ContainerOpened -> container.opened(event)
                is SlotChanged -> container.changed(event)
                WorldChanged, LeftServer -> {
                    tab = null
                    sidebar = null
                    entities.clear()
                }
                else -> Unit
            }
        }
        fun opened(id: Int, slots: List<Item?>): List<GameEvent> =
            if (slots.isEmpty()) emptyList() else listOf(ContainerOpened(id, container.title.takeIf { id != ContainerState.INVENTORY }, slots.size)) + slots.withIndex().filter { it.value != null }.map { SlotChanged(it.index, it.value) }
        // @keep The menu that was open is opened again, because the capture's next slot updates are its own and would land in the inventory. It opens a tick after the join, so the join's HUD is drawn before the old menu refills what the leave should have cleared
        val menu = if (container.id == ContainerState.INVENTORY) emptyList() else opened(container.id, container.slots.toList())
        val last = before.last()
        val joined = listOfNotNull(tab, sidebar) + opened(ContainerState.INVENTORY, container.inventorySlots.toList()) + entities.values
        return joined.map { Captured(last.time, it, last.tick?.let { Int.MIN_VALUE }) } + menu.map { Captured(last.time, it, last.tick?.let { JOINED }) }
    }

    private inner class Cut(val feature: Feature, val events: List<Captured>, val index: Int, private val start: Long, fixture: Path) {
        private val journal = journal(fixture)
        val time = events[index - 1].time
        val at = "replaying $fixture, at +%.1fs".format(Locale.ROOT, (time - start) / 1000.0)
        val joined = sentOnJoin(events.subList(0, index)) + events.subList(index, events.size)

        fun fed(part: List<Captured>, after: Int = index) = journal.during(part, events[after - 1].tick)

        fun played(how: String, rest: List<Captured>, saved: Boolean, restAfter: Int = index, disturb: (Harness) -> Unit): String {
            val session = fresh(feature.id)
            play(session.game, events.subList(0, index), fed = journal.during(events.subList(0, index)))
            disturb(session)
            return recorded(session, start, rest, saved, fed(rest, restAfter)).also {
                assertEquals(emptyMap(), session.game.metrics.snapshot().failures, "${feature.id} threw after $how, $at")
            }
        }
    }

    private fun eachCut(body: (Cut) -> Unit): List<DynamicTest> = ciTree().features.map { feature ->
        dynamicTest(feature.id) {
            for (fixture in fixtures(feature)) {
                val events = events(feature, fixture)
                val ticks = events.indices.filter { it == 0 || events[it].tick == null || events[it].tick != events[it - 1].tick }
                for (index in (1..3).map { ticks[ticks.size * it / 4] }.filter { it > 0 }.distinct()) body(Cut(feature, events, index, events.first().time, fixture))
            }
        }
    }

    @TestFactory
    fun `a feature switched off for a tick shows what a clean replay does once the world changes`() = eachCut { cut ->
        val events = cut.events
        val hop = (cut.index until events.size).firstOrNull { events[it].event == WorldChanged || events[it].event == LeftServer }
        val until = if (hop == null) emptyList() else events.subList(cut.index, hop)
        val after = if (hop == null) listOf(Captured(cut.time, WorldChanged, events[cut.index - 1].tick?.let { Int.MIN_VALUE })) + cut.joined else events.subList(hop, events.size)
        val afterAt = hop ?: cut.index
        val clean = cut.played("a clean replay", after, saved = false, restAfter = afterAt) { play(it.game, until, fed = cut.fed(until)) }
        val switched = cut.played("it was switched off and on", after, saved = false, restAfter = afterAt) { session ->
            session.readout().feature.enabled = false
            session.game.tick(cut.time)
            session.readout().feature.enabled = true
            session.game.tick(cut.time)
            play(session.game, until, fed = cut.fed(until))
        }
        assertEquals(clean, switched, "${cut.feature.id} kept something outside the world, or heard something twice, when it was switched off and on, ${cut.at}")
    }

    @TestFactory
    fun `a feature that was off while the player left comes back as one that stayed on`() = eachCut { cut ->
        fun rejoined(off: Boolean) = cut.played(if (off) "the player left while it was off" else "the player left", cut.joined, saved = true) { session ->
            if (off) {
                session.readout().feature.enabled = false
                session.game.tick(cut.time)
            }
            session.game.post(cut.time, LeftServer)
            session.game.tick(cut.time)
            session.readout().feature.enabled = true
        }
        assertEquals(rejoined(off = false), rejoined(off = true), "${cut.feature.id} shows or saves something else after a rejoin when it was off while the player left: one of the two kept the server it left, ${cut.at}")
    }

    @TestFactory
    fun `a feature locked to an area does nothing outside it`(): List<DynamicTest> =
        ciTree().features.filter { it.area != Area.ANYWHERE }.map { feature ->
            dynamicTest(feature.id) {
                val untouched = feature.state?.encode()
                eachFixture(feature) { fixture, session ->
                    val game = session.game
                    val state = session.readout().feature.state
                    game.post(0, TabList(lines("Area: Somewhere Else")))
                    game.post(0, Sidebar(lines = lines("⏣ Somewhere Else")))
                    val outside = readCapture(fixture).filter { it.event !is TabList && it.event !is Sidebar }
                    play(game, outside, fed = journal(fixture), posted = { time, event, kept ->
                        val where = "outside ${feature.area}, replaying $fixture, after $event at $time"
                        assertTrue(kept, "${feature.id} hid a line $where")
                        assertEquals(null, game.replaced, "${feature.id} replaced a text $where")
                        assertEquals(emptyList(), game.messages, "${feature.id} spoke $where")
                    }, ticked = {
                        val where = "outside ${feature.area}, replaying $fixture"
                        assertEquals(null, session.readout().hud, "${feature.id} showed its HUD $where")
                        assertEquals(emptyMap(), session.readout().slots, "${feature.id} marked slots $where")
                        assertEquals(untouched, state?.encode(), "${feature.id} saved something $where")
                    })
                }
            }
        }

    @Test
    fun `play ticks once for the events of one recorded client tick`() {
        val game = fresh(ciTree().features.first().id).game
        val death = chat("Zealot was slain")
        val bar = ActionBar(text("Kills: 4"))
        val ticks = ArrayList<Long>()
        play(
            game,
            listOf(
                Captured(1794683683200, death, tick = 4),
                Captured(1794683683200, bar, tick = 4),
                Captured(1794683683201, death, tick = 5),
            ),
            ticked = { ticks += it },
        )
        assertEquals(listOf(1794683683200, 1794683683201), ticks)
    }

    @Test
    fun `play hands the API what the game does, in the order it does, before the features hear it`() {
        val game = fresh(ciTree().features.first().id).game
        fun first(fixture: String, found: (GameEvent) -> Boolean) = readCapture(root.resolve(fixture)).first { found(it.event) }
        val slain = first("slayer-tracker/quests.jsonl") { (it as? SystemMessage)?.text?.plain == "☠ NICE! SLAYER BOSS SLAIN!" }
        val afk = first("quieter-afk/open-and-leave.jsonl") { (it as? ContainerOpened)?.title?.plain?.startsWith("AFK Rewards") == true }
        val kill = readCapture(root.resolve("zealot-tracker/kills.jsonl")).dropWhile { it.event !is EntityDied }.take(2)
        val boss = first("boss-tracer/slayer-boss.jsonl") { (it as? EntitySeen)?.name?.plain?.startsWith("☠ Revenant Horror") == true }
        val events = (listOf(slain, afk, Captured(slain.time, Hit("minecraft:ender_dragon"))) + kill + boss).map { it.copy(time = slain.time, tick = 7) }
        // @keep The journal the game wrote for that tick, read from the five events above, each after as many of them as the game had posted
        val journal = listOf(
            0 to Observation.Chat((slain.event as SystemMessage).text.plain),
            2 to Observation.Container((afk.event as ContainerOpened).title?.plain),
            3 to Observation.Hit("minecraft:ender_dragon"),
            5 to Observation.Kill((kill.first().event as EntityDied).name.plain),
            6 to Observation.SlayerBoss((boss.event as EntitySeen).name.plain),
        )
        val handed = ArrayList<String>()
        game.feeds.journal = Journal { _, record -> if (record is Observation) handed += record.javaClass.simpleName }
        play(game, events, posted = { _, event, _ -> handed += "(posted) ${event.javaClass.simpleName}" }, fed = sortedMapOf(7 to journal.map { (before, record) -> Fed(slain.time, record, before) }))
        assertEquals(
            listOf(
                "Chat", "(posted) SystemMessage", "Container", "(posted) ContainerOpened", "Hit", "(posted) Hit",
                "(posted) EntityDied", "Kill", "(posted) ActionBar", "SlayerBoss", "(posted) EntitySeen",
            ),
            handed,
        )
    }

    /** @keep A fixture of the given capture lines, retimed into one tick at the time of the first. */
    private fun oneTick(lines: List<String>, tick: Int): Path {
        val time = Json.parseToJsonElement(lines.first()).jsonObject.getValue("t")
        val fixture = createTempFile("replay-order", ".jsonl")
        fixture.writeText(lines.joinToString("\n", postfix = "\n") { line ->
            JsonObject(Json.parseToJsonElement(line).jsonObject + mapOf("t" to time, "tick" to JsonPrimitive(tick))).toString()
        })
        return fixture
    }

    @Test
    fun `play hands the API a tick's chat and events in the order the capture has them`() {
        val shared = root.resolve("shared/activity-handovers.jsonl").readLines()
        val death = shared.indices.first { "\"type\":\"death\"" in shared[it] && "Zealot" in shared[it] && "Combat" in shared[it + 1] }
        val eye = shared.indexOfFirst { "\"type\":\"feed.chat\"" in it && "You placed a Summoning Eye" in it }
        val fixture = oneTick(listOf(shared[death], shared[death + 1], shared[eye], shared[eye + 1]), tick = 9)
        val session = fresh("zealot-tracker")
        val feature = session.readout().feature
        play(session.game, events(feature, fixture), fed = journal(fixture))
        assertEquals(1, (feature.state!!.value as ZealotDrops).kills, "The zealot died before the player placed their eye, so it counts")
    }

    @Test
    fun `play hands the API a journal record whose event the fixture left out`() {
        val shared = root.resolve("shared/activity-handovers.jsonl").readLines()
        val line = shared.first { "\"type\":\"system\"" in it }
        val time = Json.parseToJsonElement(line).jsonObject.getValue("t").jsonPrimitive.long
        val fixture = createTempFile("replay-order", ".jsonl")
        // @keep The game journals a hit on the dragon as it posts the hit, and this cut kept the record but not the hit, ten seconds before its window
        fixture.writeText(journalLine(time - 10_000, Observation.Hit("minecraft:ender_dragon"), 1) + "\n" + line + "\n")
        val game = fresh(ciTree().features.first().id).game
        val seen = ArrayList<Activity?>()
        play(game, readCapture(fixture), posted = { _, _, _ -> seen += game.api.activity }, fed = journal(fixture))
        assertEquals(listOf<Activity?>(Activity.Dragon), seen)
    }

    @Test
    fun `play ticks after every event when the capture recorded no client tick`() {
        val game = fresh(ciTree().features.first().id).game
        val line = chat("hello")
        val ticks = ArrayList<Long>()
        val events = listOf(Captured(100, line), Captured(101, line), Captured(149, line))
        play(game, events, ticked = { ticks += it })
        assertEquals(events.map { it.time }, ticks)
    }
}
