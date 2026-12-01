package io.github.noxaur.dragen.core.capture

import io.github.noxaur.dragen.api.Box
import io.github.noxaur.dragen.api.GameSystem
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.feed.SeenBossBar
import io.github.noxaur.dragen.api.feed.SeenEntity
import io.github.noxaur.dragen.api.feed.SeenPart
import io.github.noxaur.dragen.api.world.BlockArea
import io.github.noxaur.dragen.debug.capture.handTo
import io.github.noxaur.dragen.debug.capture.journalLines
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JournalRecordTest {
    private val area = BlockArea(1, 2, 3, 4, 5, 6)

    private val samples: List<JournalRecord> = listOf(
        JournalRecord.Opened(JournalRecord.FORMAT, false),
        JournalRecord.Watched(mapOf("dragon" to JournalRecord.Wants(listOf("minecraft:beacon"), listOf(area), listOf("minecraft:ender_dragon")))),
        JournalRecord.Repeat(3),
        Observation.Time(40),
        Observation.ClockTick(41),
        Observation.Clear,
        Observation.Block(1, 2, 3, "minecraft:end_portal_frame[eye=true]"),
        Observation.Chat("☠ The Strong Dragon has spawned!"),
        Observation.Self("Player1"),
        Observation.TabList(listOf("Area: The End", "")),
        Observation.Sidebar(listOf("DRAGON SIM", "Health: 5M")),
        Observation.Container("AFK Rewards · 15:00"),
        Observation.Container(null),
        Observation.Hit("minecraft:ender_dragon"),
        Observation.Kill("[Lv55] Zealot 0/13000"),
        Observation.SlayerBoss("☠ Revenant Horror I 1.5M/3.8M❤"),
        Observation.BossBars(listOf(SeenBossBar("Strong Dragon", 0.25))),
        Observation.Entities(listOf(SeenEntity(9, "minecraft:ender_dragon", Vec3(0.5, 60.0, -1.25), 1.5, -2.0, "Dragon", listOf(SeenPart("head", Box(Vec3(0.0, 1.0, 2.0), Vec3(3.0, 4.0, 5.0))))))),
        Observation.Tick,
        Observation.Forget(area),
        Observation.World,
    )

    private fun line(record: JournalRecord) = journalLine(7, record, 3)

    private fun read(line: String) = checkNotNull(readJournal(Json.parseToJsonElement(line).jsonObject))

    @Test
    fun `every kind of journal record has a sample here`() {
        val kinds = JournalRecord.serializer().descriptor.getElementDescriptor(1).elementNames.toSet()
        assertEquals(kinds, samples.map { line(it).substringAfter("\"type\":\"").substringBefore('"') }.toSet(), "Add a sample of each new kind to samples.")
        assertEquals(Observation.serializer().descriptor.getElementDescriptor(1).elementNames.toSet() + setOf("feed.journal", "feed.watch", "feed.repeat"), kinds)
    }

    @Test
    fun `each kind reads back from its line as it was written, and refuses a field it does not have`() {
        for (sample in samples) {
            val line = line(sample)
            assertEquals(line, line(read(line)))
            val json = Json.parseToJsonElement(line).jsonObject
            val extra = JsonObject(json + ("data" to JsonObject(json.getValue("data").jsonObject + ("note" to JsonPrimitive("private message"))))).toString()
            assertFailsWith<IllegalStateException>(extra) { read(extra) }
        }
    }

    @Test
    fun `each observation is handed to the feed as the call that writes it`() {
        val lines = ArrayList<String>()
        val feeds = Feeds(GameSystem { 7 }) { 7 }
        feeds.journal = journalLines(lines) { 3 }
        for (observation in samples.filterIsInstance<Observation>()) {
            lines.clear()
            val line = line(observation)
            (read(line) as Observation).handTo(feeds)
            assertEquals(listOf(line), lines.filterNot { "\"feed.watch\"" in it })
        }
    }
}
