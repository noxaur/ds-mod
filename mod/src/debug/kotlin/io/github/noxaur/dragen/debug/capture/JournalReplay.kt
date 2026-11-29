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

/** @keep A journal that writes each line as the capture writer would, with the client tick [tick] gives. */
fun journalLines(lines: MutableList<String>, tick: () -> Int) = Journal { time, record -> lines += journalLine(time, record, tick()) }

/** @keep Hands a capture's feed journal back to the API's feeds, call by call, setting the wall time each was made at.
 * Each recorded area watched only while something read it, and stopping cleared what it saw, so at each watch the replay
 * tells [onWatch] what each area watched for the test's readers to follow, reads the feed's watch as the edge did, and
 * fails where a recorded area stopped and the same area here still watches. Lines outside the journal are left alone. */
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

    /** @keep True while what the recorded API read from the world is not all in the journal: from a marker that says the
     * feeds were fed before it, to the next change of world. The API's own counters, its ids and diagnostics, are never
     * in it, and restart with the replay. */
    var missing = false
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
                missing = record.fedBefore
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
                if (record == Observation.World) missing = false
                if (record == Observation.Tick) onTick(json.getValue("tick").jsonPrimitive.long)
            }
        }
    }
}
