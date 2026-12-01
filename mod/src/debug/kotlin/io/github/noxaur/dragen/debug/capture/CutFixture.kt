package io.github.noxaur.dragen.debug.capture

import io.github.noxaur.dragen.core.capture.Captured
import io.github.noxaur.dragen.core.capture.Feeds
import io.github.noxaur.dragen.core.capture.JournalRecord
import io.github.noxaur.dragen.core.capture.Observation
import io.github.noxaur.dragen.core.capture.PlayerNames
import io.github.noxaur.dragen.core.capture.Redactor
import io.github.noxaur.dragen.core.capture.captureLine
import io.github.noxaur.dragen.core.capture.rawCaptureLine
import io.github.noxaur.dragen.core.capture.readCaptureLine
import io.github.noxaur.dragen.core.capture.readJournal
import io.github.noxaur.dragen.core.config.SettingsTree
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.ContainerOpened
import io.github.noxaur.dragen.core.game.ContainerState.Companion.INVENTORY
import io.github.noxaur.dragen.core.game.EntityFilter
import io.github.noxaur.dragen.core.game.EntityGone
import io.github.noxaur.dragen.core.game.EntityRenamed
import io.github.noxaur.dragen.core.game.EntitySeen
import io.github.noxaur.dragen.core.game.EntityTable
import io.github.noxaur.dragen.core.game.GameEvent
import io.github.noxaur.dragen.core.game.FloatingText
import io.github.noxaur.dragen.core.game.HeadPlaced
import io.github.noxaur.dragen.core.game.Item
import io.github.noxaur.dragen.core.game.LeftServer
import io.github.noxaur.dragen.core.game.Sidebar
import io.github.noxaur.dragen.core.game.SidebarState
import io.github.noxaur.dragen.core.game.SlotChanged
import io.github.noxaur.dragen.core.game.SystemMessage
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.core.game.TabState
import io.github.noxaur.dragen.core.game.WorldChanged
import io.github.noxaur.dragen.core.game.view
import io.github.noxaur.dragen.edge.toText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import net.minecraft.network.chat.Component
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createFile
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.useLines

fun cutFixture(
    capture: Path,
    fixture: Path,
    seconds: ClosedFloatingPointRange<Double>,
    types: Set<String>,
    area: Area,
    info: List<String> = emptyList(),
    system: Regex? = null,
    entities: List<EntityFilter> = emptyList(),
    journal: Boolean = false,
    feeds: Set<String>? = null,
): Pair<Int, Int> {
    // @keep The API derives the slayer boss's tier from the name over it, so a replay of the journal needs that entity even when no feature reads it
    val entities = if (journal) (entities + Feeds.ENTITIES).distinct() else entities
    val dropped = types.filter { it.startsWith('-') }.map { it.drop(1) }.toSet()
    val kept = types + buildSet {
        if ("container" in types && "slot" !in dropped) add("slot")
        if (area != Area.ANYWHERE) add("world")
        if (area.key != null) add("tablist")
        if (area.place != null) add("sidebar")
        if (entities.isNotEmpty()) addAll(listOf("seen", "renamed", "gone", "world", "left"))
    }
    val rows = if ("tablist" in types) info + listOfNotNull(area.key) else listOfNotNull(area.key)
    val everyTab = "tablist" in types && info.isEmpty()
    val redactor = Redactor(PlayerNames.of(capture))
    var origin = -1L
    var tab: TabList? = null
    var sidebar: Sidebar? = null
    var shown: List<String?>? = null
    var place: String? = null
    var open: ContainerOpened? = null
    val slots = sortedMapOf<Int, Item>()
    var inventory = emptyMap<Int, Item>()
    var container: ContainerOpened? = null
    var start: Map<Int, Item>? = null
    val held = EntityTable()
    var heldAtStart = emptyList<GameEvent>()
    fun begin() {
        container = open?.copy(kept = false)
        start = slots.toMap()
        heldAtStart = held.values.filter { seen -> entities.any { it.matches(seen) } }
    }
    val events = ArrayList<Captured>()
    fun lacks(type: String) = capture.useLines { lines -> lines.none { "\"type\":\"$type\"" in it } }
    val snapshots = EntitySnapshots(floating = "floating" in types && lacks("floating"), named = entities.isNotEmpty() && lacks("seen")).takeIf { it.floating || it.named }
    capture.useLines { lines ->
        for (line in lines.filter(String::isNotBlank)) {
            val time = line.substringAfter("\"t\":").takeWhile(Char::isDigit).toLong()
            if (origin < 0) origin = time
            val type = line.substringAfter("\"type\":\"").substringBefore('"')
            val second = (time - origin) / 1000.0
            if (second > seconds.endInclusive) break
            val read = when {
                type == "entities" && snapshots != null -> snapshots.read(line)
                type in kept -> listOf(checkNotNull(readCaptureLine(line)) { "A line of a kept type did not read: $line" })
                else -> continue
            }
            for (captured in read) {
                val event = captured.event
                val tick = captured.tick
                val before = second < seconds.start
                if (!before && start == null) begin()
                if (event is ContainerOpened) {
                    if (open?.id == INVENTORY) inventory = slots.toMap()
                    open = event
                    slots.clear()
                    if (event.kept) slots.putAll(inventory)
                }
                if (event is SlotChanged) event.item.let { item -> if (item == null) slots.remove(event.slot) else slots[event.slot] = item }
                if (held.apply(event)) {
                    if (!before) entities.view(held.before, held.after, event)?.let { events += Captured(time, it, tick) }
                    continue
                }
                if (event == WorldChanged || event == LeftServer) {
                    held.clear()
                    snapshots?.clear()
                }
                if (event == WorldChanged) {
                    if (before) {
                        tab = null
                        sidebar = null
                    }
                    shown = null
                    place = null
                }
                when {
                    event is TabList -> {
                        val state = TabState().apply { update(event.rows) }
                        val values = rows.map(state::info)
                        if (before) tab = event else if (everyTab || values != shown) events += Captured(time, event, tick)
                        shown = values
                    }
                    event is Sidebar -> {
                        val now = SidebarState().apply { update(event) }.place
                        if (before) sidebar = event else if ("sidebar" in types || now != place) events += Captured(time, event, tick)
                        place = now
                    }
                    event is ContainerOpened && !before -> {
                        events += Captured(time, event.copy(kept = false), tick)
                        if (event.kept && "slot" in kept) slots.forEach { (slot, item) -> events += Captured(time, SlotChanged(slot, item), tick) }
                    }
                    before -> Unit
                    event !is SystemMessage || system == null || system.containsMatchIn(event.text.plain) -> events += Captured(time, event, tick)
                }
            }
        }
    }
    if (start == null) begin()
    val startSlots = checkNotNull(start) { "begin sets the slots the window starts with" }.takeIf { "slot" in kept }.orEmpty()
    val state = listOfNotNull(tab, sidebar, container) + startSlots.map { (slot, item) -> SlotChanged(slot, item) } + heldAtStart
    val opened = origin + (seconds.start * 1000).toLong()
    val cut = state.map { captureLine(opened, redactor.redact(it)) } + events.map { captureLine(it.time, redactor.redact(it.event), it.tick) }
    val lines = if (journal) (cut + journalLines(capture, seconds, redactor, feeds)).sortedBy { it.substringAfter("\"t\":").takeWhile(Char::isDigit).toLong() } else cut
    write(capture, fixture, lines)
    return lines.size to redactor.count
}

private fun write(capture: Path, fixture: Path, lines: List<String>) {
    val others = capture.toAbsolutePath().parent.listDirectoryEntries("*.jsonl")
    val leaked = PlayerNames.leaked(PlayerNames.of(capture, *others.toTypedArray()), lines.joinToString("\n"))
    check(leaked.isEmpty()) {
        "The fixture would hold the player names $leaked, which a capture in ${capture.parent} shows. Teach PlayerNames " +
            "where they stand from a capture that shows the line, then cut the fixture again."
    }
    Files.createDirectories(fixture.parent)
    Files.write(fixture, lines)
}

fun cutJournal(capture: Path, fixture: Path, seconds: ClosedFloatingPointRange<Double>): Pair<Int, Int> {
    val redactor = Redactor(PlayerNames.of(capture))
    val lines = journalLines(capture, seconds, redactor)
    write(capture, fixture, lines)
    return lines.size to redactor.count
}

private fun journalLines(capture: Path, seconds: ClosedFloatingPointRange<Double>, redactor: Redactor, feeds: Set<String>? = null): List<String> {
    val cut = JournalCut(seconds.start)
    var origin = -1L
    capture.useLines { lines ->
        for (line in lines.filter(String::isNotBlank)) {
            val json = Json.parseToJsonElement(line).jsonObject
            val time = json.getValue("t").jsonPrimitive.long
            if (origin < 0) origin = time
            val second = (time - origin) / 1000.0
            if (second > seconds.endInclusive) break
            val record = readJournal(json) ?: continue
            if (feeds != null && !frames(record) && json.getValue("type").jsonPrimitive.content.removePrefix("feed.") !in feeds) continue
            cut.line(second, record, checkNotNull(redactor.line(line)) { "The Redactor keeps every journal line." })
        }
    }
    return compactJournal(cut.lines)
}

/** @keep A journal still opens, counts its ticks and changes world when a cut keeps only the feeds a feature's reads come from */
private fun frames(record: JournalRecord) = record !is Observation || record == Observation.Tick || record == Observation.World

fun main(args: Array<String>) {
    val (capture, feature, name, window) = args
    val journal = "--journal" in args
    val options = args.drop(4).filter { it != "--journal" }.chunked(2).associate { (flag, value) -> flag to value }
    val (from, to) = window.split('-').map(String::toDouble)
    val types = (options["--types"] ?: "system,tablist").split(',').toSet()
    val (written, players) = if (feature.startsWith("api/")) {
        cutJournal(Path.of(capture), Path.of("src/test/resources/$feature/$name.jsonl"), from..to)
    } else {
        val ids = feature.split(',')
        val found = ids.map { id -> SettingsTree().features.singleOrNull { it.id == id } ?: error("No feature has the id $id, and it is no area of the API under api/.") }
        val areas = found.map { it.area }.filter { it != Area.ANYWHERE }.distinct()
        check(areas.size <= 1) { "The features $ids are locked to different areas $areas, so no one cut keeps the rows that tell each." }
        // @keep A fixture replayed through several features lives once in shared/, and each feature's folder holds its transcript, written empty here so the next replay writes it
        val folder = if (ids.size > 1) "shared" else feature
        if (ids.size > 1) for (id in ids) Path.of("src/test/resources/features/$id/$name.txt").takeIf { !it.exists() }?.createParentDirectories()?.createFile()
        cutFixture(
            Path.of(capture),
            Path.of("src/test/resources/features/$folder/$name.jsonl"),
            from..to,
            types,
            areas.singleOrNull() ?: Area.ANYWHERE,
            options["--info"]?.split(',').orEmpty(),
            options["--system"]?.let(::Regex),
            found.flatMap { it.entityFilters }.distinct(),
            journal,
            options["--feeds"]?.split(',')?.toSet(),
        )
    }
    println("Wrote $written lines for $feature/$name, with $players players renamed.")
}

/** @keep A capture recorded before text displays and entities were events holds only the table of entities, so a cut reads them back as the edge posts them */
private class EntitySnapshots(val floating: Boolean, val named: Boolean) {
    private val texts = HashMap<String, String>()
    private val names = HashMap<Int, String>()

    fun clear() = names.clear()

    fun read(line: String): List<Captured> {
        val json = Json.parseToJsonElement(line).jsonObject
        val data = json.getValue("data").jsonObject
        val entries = data.getValue("entries").jsonObject
        val events = ArrayList<GameEvent>()
        if (named && data["full"]?.jsonPrimitive?.boolean == true) for (id in names.keys - entries.keys.mapNotNull(String::toIntOrNull).toSet()) events += EntityGone(id)
        for ((key, entry) in entries) {
            val id = key.toIntOrNull()
            if (entry !is JsonObject) {
                texts.remove(key)
                if (id in names) events += EntityGone(checkNotNull(id))
                continue
            }
            if (floating) text(key, entry)?.let(events::add)
            if (named && id != null) name(id, entry)?.let(events::add)
        }
        for (event in events) if (event is EntityGone) names.remove(event.id)
        return events.map { Captured(json.getValue("t").jsonPrimitive.long, it, json["tick"]?.jsonPrimitive?.int) }
    }

    private fun text(key: String, entry: JsonObject): GameEvent? {
        if (entry["entity"]?.jsonPrimitive?.content != "minecraft:text_display") return null
        val text = entry["text"]?.jsonObject?.get("text")?.jsonPrimitive?.content ?: return null
        if (text.isEmpty() || texts.put(key, text) == text) return null
        return FloatingText(Component.literal(text).toText())
    }

    private fun name(id: Int, entry: JsonObject): GameEvent? {
        val name = entry["name"]?.jsonObject?.get("text")?.jsonPrimitive?.content ?: return null
        val text = Component.literal(name).toText()
        return when (names.put(id, name)) {
            null -> EntitySeen(id, entry.getValue("entity").jsonPrimitive.content, text)
            name -> null
            else -> EntityRenamed(id, text)
        }
    }
}

private class JournalCut(private val from: Double) {
    private val standing = LinkedHashMap<Class<*>, String>()
    private var carried = emptyList<String>()
    private val since = ArrayList<String>()
    private var open = false
    private var boundary = true
    private val tick = ArrayList<String>()
    private val kept = ArrayList<String>()

    val lines get() = carried + since + kept

    fun line(second: Double, record: JournalRecord, line: String) {
        if (!open && record == Observation.World) {
            carried = standing.values.toList()
            since.clear()
        }
        if (!open && boundary && second >= from) open = true
        boundary = record == Observation.Tick
        if (open) {
            tick += line
            if (boundary) {
                kept += tick
                tick.clear()
            }
            return
        }
        since += line
        if (record is JournalRecord.Opened || record is JournalRecord.Watched || record is Observation.Self) standing[record.javaClass] = line
    }
}
