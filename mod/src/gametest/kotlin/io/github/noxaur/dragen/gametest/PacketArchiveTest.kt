package io.github.noxaur.dragen.gametest

import io.github.noxaur.dragen.debug.archive.ArchiveReader
import io.github.noxaur.dragen.debug.archive.ArchiveRecord
import io.github.noxaur.dragen.debug.archive.ArchiveWriter
import io.github.noxaur.dragen.debug.archive.PacketArchive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import java.nio.file.Files
import java.util.BitSet
import java.util.Properties
import java.util.concurrent.TimeUnit
import kotlin.io.path.readLines

/** @keep Singleplayer hands packets over in memory, so only a dedicated server's TCP connection decodes frames for the archive to keep. */
private fun ClientGameTestContext.archivedSession(): ArchiveWriter {
    val small = Properties().apply {
        setProperty("view-distance", "2")
        setProperty("simulation-distance", "2")
    }
    lateinit var writer: ArchiveWriter
    worldBuilder().createServer(small).use { server ->
        server.connect().use {
            waitTicks(5)
            server.runCommand("tellraw @a \"Archive check: a Summoning Eye\"")
            server.runCommand("execute at @a run summon zombie ~ ~ ~3 {NoAI:1b,Silent:1b,CustomName:\"Eye Keeper\"}")
            waitTicks(5)
            writer = checkNotNull(computeOnClient<ArchiveWriter?, Nothing> { PacketArchive.off() }) { "Joining a server opened no packet archive" }
            runOnClient<Nothing> { PacketArchive.on() }
        }
    }
    waitFor({ _ -> writer.awaitClosed(1) }, 200)
    check(writer.failure == null) { "The archive failed: ${writer.failure}" }
    return writer
}

class PacketArchiveTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        val writer = context.archivedSession()
        ArchiveReader(writer.file).use { reader ->
            check(reader.header.server.startsWith("localhost")) { "The header names the server ${reader.header.server}" }
            val phases = mutableListOf<String>()
            val frames = BitSet()
            var last: ArchiveRecord.Note? = null
            reader.records().forEach { record ->
                when (record) {
                    is ArchiveRecord.Phase -> phases += record.phase
                    is ArchiveRecord.Frame -> frames.set(record.seq)
                    is ArchiveRecord.Gap -> error("The archive dropped frames or notes in a short session: $record")
                    ArchiveRecord.Rolled -> error("A short session rolled into a second part")
                    is ArchiveRecord.Note -> {
                        check(frames[record.seq]) { "A note names frame ${record.seq}, which the archive lacks" }
                        last?.let { before ->
                            check(record.seq > before.seq && (record.tick > before.tick || record.tick == before.tick && record.ordinal == before.ordinal + 1)) {
                                "Notes are out of the order their frames came: $before then $record"
                            }
                        }
                        last = record
                    }
                }
            }
            check(reader.complete) { "The archive did not end cleanly: ${reader.problem}" }
            check(phases == listOf("login", "configuration", "play")) { "The archive's phases were $phases" }
            check(frames.nextSetBit(0) == 0) { "The first frame kept was ${frames.nextSetBit(0)}" }
        }
    }
}

/** @keep The reader runs in a JVM of its own, so it gets what is left of the test's time cap and is killed at its end, its output going to a file
 * that no pipe can fill. */
class PacketArchiveReadTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        val started = System.nanoTime()
        val classpath = checkNotNull(System.getProperty("dragen.reader")) { "runProdClientGameTest passes the reader's classpath as -Ddragen.reader" }
        val writer = context.archivedSession()
        val types = "system_chat,add_entity,set_entity_data,select_known_packs,finish_configuration"
        val output = Files.createTempFile("dragen-reader", ".jsonl")
        val process = ProcessBuilder(
            ProcessHandle.current().info().command().orElse("java"), "-cp", classpath,
            "io.github.noxaur.dragen.debug.archive.ReadArchiveKt", writer.file.toString(), "--type", types,
        ).redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(output.toFile()).start()
        val left = TimeUnit.SECONDS.toNanos(TestClock.CAP_SECONDS.toLong() - CHECKS_SECONDS) - (System.nanoTime() - started)
        if (!process.waitFor(left, TimeUnit.NANOSECONDS)) {
            process.destroyForcibly().waitFor()
            error("The reader did not finish in the %.1f s left of the test's %.0f s cap, so it was killed".format(left.coerceAtLeast(0) / 1e9, TestClock.CAP_SECONDS))
        }
        check(process.exitValue() == 0) { "The reader exited ${process.exitValue()}, so it found gaps, damage or frames it could not decode; its stderr is above" }
        val lines = output.readLines().map { Json.parseToJsonElement(it).jsonObject }
        Files.delete(output)
        fun JsonObject.type() = getValue("type").jsonPrimitive.content
        check(lines.indexOfFirst { it.type() == "minecraft:select_known_packs" } < lines.indexOfFirst { it.type() == "minecraft:finish_configuration" }) { "The configuration is not whole" }
        val chat = lines.singleOrNull { it.type() == "minecraft:system_chat" && "Archive check" in it.toString() }
        check(chat != null && "Summoning Eye" in chat.getValue("packet").jsonObject.getValue("content").jsonPrimitive.content && "tick" in chat) { "The test's chat line was not decoded with its tick: $chat" }
        val added = lines.single { it.type() == "minecraft:add_entity" && it["entity"]?.jsonPrimitive?.content == "minecraft:zombie" }
        val named = lines.filter { it.type() == "minecraft:set_entity_data" && it["entity"]?.jsonPrimitive?.content == "minecraft:zombie" }
        check(named.any { it["tick"]?.jsonPrimitive?.int == added.getValue("tick").jsonPrimitive.int && it.getValue("ordinal").jsonPrimitive.int > added.getValue("ordinal").jsonPrimitive.int }) {
            "The zombie's data, bundled with its spawn, was not handled in the spawn's tick after it: $added, $named"
        }
    }

    private companion object {
        const val CHECKS_SECONDS = 1L
    }
}
