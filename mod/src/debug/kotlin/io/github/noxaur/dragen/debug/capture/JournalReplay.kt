package io.github.noxaur.dragen.debug.capture

import io.github.noxaur.dragen.api.ClockFeed
import io.github.noxaur.dragen.api.GameSystem
import io.github.noxaur.dragen.api.feed.GameFeed
import io.github.noxaur.dragen.api.feed.Watch
import io.github.noxaur.dragen.core.capture.Feeds
import io.github.noxaur.dragen.core.capture.Journal
import io.github.noxaur.dragen.core.capture.JournalRecord
import io.github.noxaur.dragen.core.capture.Observation
import io.github.noxaur.dragen.core.capture.journalLine
import io.github.noxaur.dragen.core.capture.readJournal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Path
import kotlin.io.path.useLines

fun journalLines(lines: MutableList<String>, tick: () -> Int) = Journal { time, record -> lines += journalLine(time, record, tick()) }

class JournalReplay(
    private val feed: GameFeed,
    clock: ClockFeed,
    private val wall: (Long) -> Unit,
    private val onWatch: (Map<String, Watch>) -> Unit = {},
    private val onTick: (tick: Long) -> Unit = {},
) {
    constructor(system: GameSystem, wall: (Long) -> Unit, onWatch: (Map<String, Watch>) -> Unit = {}, onTick: (tick: Long) -> Unit = {}) :
        this(system.feed, system.clock, wall, onWatch, onTick)

    private val feeds = Feeds(feed, clock) { 0 }
    private var opened = false

    var worldUnrecorded = false
        private set

    fun play(capture: Path) {
        capture.useLines { lines -> expandJournal(lines.filter(String::isNotBlank)).forEach(::line) }
        check(opened) { "$capture holds no feed journal, so nothing was replayed. Cut it again from a capture that has one." }
    }

    private fun line(line: String) {
        val json = Json.parseToJsonElement(line).jsonObject
        val record = readJournal(json) ?: return
        check(opened || record is JournalRecord.Opened) { "The feed journal must open with its marker: $line" }
        wall(json.getValue("t").jsonPrimitive.long)
        when (record) {
            is JournalRecord.Opened -> {
                check(record.format == JournalRecord.FORMAT) { "This replay reads journal format ${JournalRecord.FORMAT}: $line" }
                opened = true
                worldUnrecorded = record.fedBefore
            }
            is JournalRecord.Watched -> {
                val recorded = record.by()
                onWatch(recorded)
                feeds.wanted
                val kept = feed.wantedBy.filter { (name, watch) -> watch != Watch.NOTHING && name !in recorded }.keys
                check(kept.isEmpty()) {
                    "Here the recorded areas $kept stopped watching, which cleared what they saw, and this replay's readers still watch them. Close them in onWatch."
                }
            }
            is JournalRecord.Repeat -> error("A repeat is expanded before it is replayed: $line")
            is Observation -> {
                record.handTo(feeds)
                if (record == Observation.World) worldUnrecorded = false
                if (record == Observation.Tick) onTick(json.getValue("tick").jsonPrimitive.long)
            }
        }
    }
}
