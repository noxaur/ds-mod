package io.github.noxaur.dragen.debug.capture

import io.github.noxaur.dragen.core.capture.JournalRecord
import io.github.noxaur.dragen.core.capture.Observation
import io.github.noxaur.dragen.core.capture.journalLine
import io.github.noxaur.dragen.core.capture.readJournal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

private val tickType = Observation.Tick.serializer().descriptor.serialName
private val repeatType = JournalRecord.Repeat.serializer().descriptor.serialName

private fun type(line: String) = line.substringAfter("\"type\":\"", "").substringBefore('"').takeIf { it.startsWith("feed.") }

/** @keep The one rule of a repeat: the same line a tick later, its client tick and any game time in it one higher. */
private fun later(line: String): String {
    val json = Json.parseToJsonElement(line).jsonObject
    val data = json.getValue("data").jsonObject
    val time = data["gameTime"]?.let { JsonObject(data + ("gameTime" to JsonPrimitive(it.jsonPrimitive.long + 1))) } ?: data
    return JsonObject(json + ("tick" to JsonPrimitive(json.getValue("tick").jsonPrimitive.long + 1)) + ("data" to time)).toString()
}

/** @keep A tick's journal is its lines from the one after a `feed.tick` through the next. A tick that is the one
 * before it a tick later, with no other line among its own, joins a run, and the run is written as one repeat. */
fun compactJournal(lines: List<String>): List<String> {
    val out = ArrayList<String>()
    val tick = ArrayList<String>()
    var last: List<String>? = null
    var lastLine = ""
    var repeats = 0
    fun flush() {
        if (repeats == 0) return
        val json = Json.parseToJsonElement(lastLine).jsonObject
        out += journalLine(json.getValue("t").jsonPrimitive.long, JournalRecord.Repeat(repeats), json.getValue("tick").jsonPrimitive.int)
        repeats = 0
    }
    for (line in lines) {
        tick += line
        if (type(line) != tickType) continue
        val journal = tick.filter { type(it) != null }
        if (journal.size == tick.size && journal == last?.map(::later)) {
            repeats++
            lastLine = line
        } else {
            flush()
            out += tick
        }
        last = journal
        tick.clear()
    }
    flush()
    return out + tick
}

fun expandJournal(lines: Sequence<String>): Sequence<String> = sequence {
    val tick = ArrayList<String>()
    var last = emptyList<String>()
    for (line in lines) {
        val type = type(line)
        if (type == repeatType) {
            val ticks = (readJournal(Json.parseToJsonElement(line).jsonObject) as JournalRecord.Repeat).ticks
            check(last.isNotEmpty() && tick.isEmpty()) { "A repeat comes right after a whole tick, and this one does not: $line" }
            repeat(ticks) {
                last = last.map(::later)
                yieldAll(last)
            }
            continue
        }
        yield(line)
        if (type == null) continue
        tick += line
        if (type == tickType) {
            last = tick.toList()
            tick.clear()
        }
    }
}
