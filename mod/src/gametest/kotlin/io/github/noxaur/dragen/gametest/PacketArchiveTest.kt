package io.github.noxaur.dragen.gametest

import io.github.noxaur.dragen.debug.archive.ArchiveFilter
import io.github.noxaur.dragen.debug.archive.ArchiveReader
import io.github.noxaur.dragen.debug.archive.ArchiveRecord
import io.github.noxaur.dragen.debug.archive.PacketArchive
import io.github.noxaur.dragen.debug.archive.readArchive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import java.nio.file.Path
import java.util.Properties

/** @keep Singleplayer hands packets over in memory, so only a dedicated server's TCP connection decodes frames for the archive to keep. */
class PacketArchiveTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        val small = Properties().apply {
            setProperty("view-distance", "2")
            setProperty("simulation-distance", "2")
        }
        lateinit var file: Path
        context.worldBuilder().createServer(small).use { server ->
            server.connect().use {
                context.waitTicks(5)
                server.runCommand("tellraw @a \"Archive check: a Summoning Eye\"")
                context.waitTicks(5)
                file = checkNotNull(context.computeOnClient<Path?, Nothing> { PacketArchive.off() }) { "Joining a server opened no packet archive" }
                context.runOnClient<Nothing> { PacketArchive.on() }
            }
        }
        context.waitFor({ _ -> ArchiveReader(file).use { it.records().count(); it.complete } }, 200)
        val records = ArchiveReader(file).use { reader ->
            check(reader.header.server.startsWith("localhost")) { "The header names the server ${reader.header.server}" }
            reader.records().toList()
        }
        val phases = records.filterIsInstance<ArchiveRecord.Phase>().map { it.phase }
        check(phases == listOf("login", "configuration", "play")) { "The archive's phases were $phases" }
        val frames = records.filterIsInstance<ArchiveRecord.Frame>().associateBy { it.seq }
        check(frames.keys.min() == 0) { "The first frame kept was ${frames.keys.min()}" }
        val notes = records.filterIsInstance<ArchiveRecord.Note>()
        check(notes.isNotEmpty() && notes.all { it.seq in frames }) { "Notes name frames the archive lacks: ${notes.filter { it.seq !in frames }}" }
        check(notes.sortedBy { it.seq } == notes.sortedWith(compareBy({ it.tick }, { it.ordinal }))) { "Notes are not in the order their frames came: $notes" }
        check(notes.groupBy { it.tick }.values.all { inTick -> inTick.map { it.ordinal } == inTick.indices.toList() }) { "Ordinals skip within a tick: $notes" }

        val lines = mutableListOf<String>()
        val summary = readArchive(file, ArchiveFilter()) { lines += it }
        val parsed = lines.map { Json.parseToJsonElement(it).jsonObject }
        check(summary.failed == 0) { "Frames that did not decode: ${parsed.filter { it["type"]?.jsonPrimitive?.content == "undecoded" }}" }
        val first = parsed.first { it.getValue("phase").jsonPrimitive.content == "configuration" }
        check(parsed.indexOf(first) < parsed.indexOfFirst { it.getValue("phase").jsonPrimitive.content == "play" }) { "Play frames came before the configuration" }
        check(parsed.any { it.getValue("type").jsonPrimitive.content == "minecraft:registry_data" }) { "The archive holds no registry data" }
        val chat = parsed.singleOrNull { it.getValue("type").jsonPrimitive.content == "minecraft:system_chat" && "Archive check" in it.toString() }
        check(chat != null && "Summoning Eye" in chat.getValue("packet").jsonObject.getValue("content").jsonPrimitive.content) { "The test's chat line was not decoded: $chat" }
        check(chat.getValue("tick").jsonPrimitive.int >= 0 && "ordinal" in chat) { "The chat line has no client tick: $chat" }
    }
}
