package io.github.noxaur.dragen.debug.archive

import io.netty.buffer.ByteBuf
import io.netty.buffer.Unpooled
import it.unimi.dsi.fastutil.ints.IntArrayList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.minecraft.SharedConstants
import net.minecraft.client.multiplayer.ClientRegistryLayer
import net.minecraft.client.multiplayer.KnownPacksManager
import net.minecraft.core.RegistryAccess
import net.minecraft.core.RegistrySynchronization.PackedRegistryEntry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.network.ProtocolInfo
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.BundlerInfo
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ClientboundStoreCookiePacket
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket
import net.minecraft.network.protocol.configuration.ClientboundRegistryDataPacket
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks
import net.minecraft.network.protocol.configuration.ConfigurationProtocols
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundBundlePacket
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket
import net.minecraft.network.protocol.game.GameProtocols
import net.minecraft.network.protocol.login.ClientboundLoginCompressionPacket
import net.minecraft.network.protocol.login.LoginProtocols
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.resources.FileToIdConverter
import net.minecraft.resources.Identifier
import net.minecraft.resources.RegistryDataLoader
import net.minecraft.server.Bootstrap
import net.minecraft.server.RegistryLayer
import net.minecraft.server.packs.repository.KnownPack
import net.minecraft.tags.TagLoader
import net.minecraft.tags.TagNetworkSerialization
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.phys.Vec3
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional
import java.util.UUID
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReadArchiveTest {
    private val dir = Files.createTempDirectory("dragen-archive-read")

    init {
        SharedConstants.tryDetectVersion()
        Bootstrap.bootStrap()
    }

    private val play = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(ClientRegistryLayer.createRegistryAccess().compositeAccess()))
    private val header get() = ArchiveHeader(SharedConstants.getCurrentVersion().name(), SharedConstants.getProtocolVersion(), 0, "test", "localhost", System.currentTimeMillis())

    private fun encode(protocol: ProtocolInfo<*>, packet: Packet<*>): ByteBuf {
        @Suppress("UNCHECKED_CAST")
        val codec = protocol.codec() as StreamCodec<ByteBuf, Packet<*>>
        return Unpooled.buffer().also { codec.encode(it, packet) }
    }

    private fun protocol(phase: String) = when (phase) {
        "login" -> LoginProtocols.CLIENTBOUND
        CONFIGURATION -> ConfigurationProtocols.CLIENTBOUND
        else -> play
    }

    /** @keep A vanilla server sends a client that shares its core pack each synced entry by id with no data, and tags that name an entry by its place in that list. */
    private val configuration: List<Packet<*>> by lazy {
        val packs = KnownPacksManager().apply { trySelectingPacks(listOf(KnownPack.vanilla("core"))) }
        packs.createResourceManager().use { resources ->
            val synced = RegistryDataLoader.SYNCHRONIZED_REGISTRIES.associate { data ->
                val files = FileToIdConverter.registry(data.key())
                data.key() to files.listMatchingResources(resources).keys.map(files::fileToId)
            }
            val static = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
            TagLoader.loadTagsForExistingRegistries(resources, static).forEach { it.apply() }
            val tags = TagNetworkSerialization.serializeTagsToNetwork(RegistryLayer.createRegistryAccess()) + synced.mapValues { (key, ids) ->
                val index = ids.withIndex().associate { (at, id) -> id to at }
                val loader = TagLoader<Int>({ id, _ -> Optional.ofNullable(index[id]) }, Registries.tagsDirPath(key))
                TagNetworkSerialization.NetworkPayload(loader.build(loader.load(resources)).mapValues { IntArrayList(it.value) })
            }
            listOf(ClientboundSelectKnownPacks(listOf(KnownPack.vanilla("core")))) +
                synced.map { (key, ids) -> ClientboundRegistryDataPacket(key, ids.map { PackedRegistryEntry(it, Optional.empty()) }) } +
                ClientboundUpdateTagsPacket(tags) + ClientboundFinishConfigurationPacket.INSTANCE
        }
    }

    /** @keep The game's order: Netty decodes a frame, bundles it, and schedules what comes out; the client handles each scheduled packet and a bundle's children in turn. */
    private inner class Connection(val writer: ArchiveWriter) {
        val session = ArchiveSession(writer)
        private val scheduled = mutableListOf<Packet<*>>()
        private var bundler: BundlerInfo.Bundler? = null

        fun send(phase: String, vararg packets: Packet<*>, handled: Boolean = true) = packets.forEach { packet ->
            val protocol = protocol(phase)
            val frame = encode(protocol, packet)
            session.frame(phase, frame)
            @Suppress("UNCHECKED_CAST")
            val decoded = (protocol.codec() as StreamCodec<ByteBuf, Packet<*>>).decode(frame.readerIndex(0))
            session.decoded(decoded)
            val bundling = bundler
            val opened = if (bundling == null) protocol.bundlerInfo()?.startPacketBundling(decoded) else null
            val out = when {
                bundling != null -> bundling.addPacket(decoded).also { if (it != null) bundler = null }
                opened != null -> null.also { bundler = opened }
                else -> decoded
            }
            if (out != null && handled) {
                session.scheduled(out)
                scheduled += out
            }
        }

        fun bundle(vararg children: Packet<*>) = checkNotNull(play.bundlerInfo()).unbundlePacket(ClientboundBundlePacket(children.map { it as Packet<in net.minecraft.network.protocol.game.ClientGamePacketListener> })) { send("play", it) }

        fun tick() {
            scheduled.forEach { packet ->
                session.handling(packet)
                session.handled()
                if (packet is ClientboundBundlePacket) packet.subPackets().forEach {
                    session.handling(it)
                    session.handled()
                }
            }
            scheduled.clear()
            session.tick()
        }
    }

    private fun session(minecraft: String = header.minecraft, part: Long = 256L shl 20, script: Connection.() -> Unit): Path {
        val file = dir.resolve("s${System.nanoTime()}$ARCHIVE_SUFFIX")
        val writer = ArchiveWriter(file, header.copy(minecraft = minecraft), partBytes = part)
        Connection(writer).apply {
            script()
            writer.close()
            check(writer.awaitClosed(10_000) && writer.failure == null) { "The archive was not written: ${writer.failure}" }
        }
        return file
    }

    private fun zombie() = ClientboundAddEntityPacket(7, UUID(0, 7), 0.0, 64.0, 0.0, 0f, 0f, EntityTypes.ZOMBIE, 0, Vec3.ZERO, 0.0)

    private val name = SynchedEntityData.DataValue(2, EntityDataSerializers.OPTIONAL_COMPONENT, Optional.of<Component>(Component.literal("Eye Keeper")))

    private val standard by lazy {
        session {
            send("login", ClientboundLoginCompressionPacket(256))
            send(CONFIGURATION, *configuration.toTypedArray())
            tick()
            send("play", ClientboundSystemChatPacket(Component.literal("You placed a Summoning Eye!"), false))
            tick()
            tick()
            bundle(zombie(), ClientboundSetEntityDataPacket(7, listOf(name)))
            tick()
            send("play", ClientboundStoreCookiePacket(Identifier.fromNamespaceAndPath("dragen", "cookie"), byteArrayOf(0x0a, 0x0b)))
            send("play", ClientboundRemoveEntitiesPacket(IntArrayList((0 until 2_500).toList())))
            tick()
        }
    }

    private data class Run(val status: Int, val lines: List<JsonObject>, val errors: List<String>)

    private fun run(file: Path, vararg args: String): Run {
        val out = mutableListOf<String>()
        val err = mutableListOf<String>()
        val status = readArchiveCommand(listOf(file.toString()) + args, { out += it }, { err += it })
        return Run(status, out.map { Json.parseToJsonElement(it).jsonObject }, err)
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun `the reader rebuilds the registries and links each packet, a bundle's children too, to the tick the client handled it`() {
        val (status, lines, errors) = run(standard)
        assertEquals(0, status, errors.joinToString("\n"))
        val registries = lines.filter { it.text("type") == "minecraft:registry_data" }
        assertEquals(RegistryDataLoader.SYNCHRONIZED_REGISTRIES.size, registries.size)
        assertTrue("minecraft:overworld" in registries.single { "dimension_type" in it.toString() }.toString())
        val played = lines.filter { it.text("phase") == "play" }
        assertEquals(
            listOf("system_chat", "bundle_delimiter", "add_entity", "set_entity_data", "bundle_delimiter", "store_cookie", "remove_entities").map { "minecraft:$it" },
            played.map { it.text("type") },
        )
        assertEquals("You placed a Summoning Eye!", played[0].getValue("packet").jsonObject.text("content"))
        assertEquals(1, played[0].getValue("tick").jsonPrimitive.int, "The chat line was handled after the first tick")
        assertTrue("tick" !in played[1] && "tick" !in played[4], "A bundle delimiter, which the client never handles, got a tick")
        assertEquals(listOf(3 to 0, 3 to 1), played.slice(2..3).map { it.getValue("tick").jsonPrimitive.int to it.getValue("ordinal").jsonPrimitive.int })
        assertEquals("Eye Keeper", played[3].getValue("packet").jsonObject.getValue("packedItems").jsonArray.single().jsonObject.text("value"))
        assertEquals("minecraft:zombie", played[3].text("entity"))
        assertTrue("2 bytes, which --bytes prints" in played[5].toString(), played[5].toString())
        assertEquals("500 more items, not shown", played[6].getValue("packet").jsonObject.getValue("entityIds").jsonArray.last().jsonPrimitive.content)
    }

    @Test
    fun `the filters pick packets by type, entity, tick, time and text, searching past what a line shows`() {
        fun types(vararg args: String) = run(standard, *args).also { assertEquals(0, it.status, it.errors.joinToString()) }.lines.map { it.text("type") }
        assertEquals(listOf("minecraft:set_entity_data"), types("--type", "set_entity_data", "--entity", "zombie", "--ticks", "3-3"))
        assertEquals(emptyList(), types("--type", "set_entity_data", "--entity", "minecraft:skeleton"))
        assertEquals(listOf("minecraft:add_entity", "minecraft:set_entity_data"), types("--ticks", "2-3"))
        assertEquals(listOf("minecraft:system_chat"), types("--grep", "summoning eye"))
        assertEquals(listOf("minecraft:remove_entities"), types("--grep", "2499"))
        assertEquals(listOf("minecraft:login_compression"), types("--type", "minecraft:login_compression", "--seconds", "0-60"))
        assertTrue("0a0b" in run(standard, "--type", "store_cookie", "--bytes").lines.single().toString())
    }

    @Test
    fun `a reconfiguration rebuilds the registries, and play frames after one that did not finish say why they did not decode`() {
        val finished = session {
            send(CONFIGURATION, *configuration.toTypedArray())
            send("play", ClientboundSystemChatPacket(Component.literal("before"), false), ClientboundStartConfigurationPacket.INSTANCE)
            send(CONFIGURATION, *configuration.toTypedArray())
            send("play", ClientboundSystemChatPacket(Component.literal("after"), false))
        }
        assertEquals(listOf("before", "after"), run(finished, "--type", "system_chat").lines.map { it.getValue("packet").jsonObject.text("content") })

        val unfinished = session {
            send(CONFIGURATION, *configuration.toTypedArray())
            send("play", ClientboundStartConfigurationPacket.INSTANCE)
            send(CONFIGURATION, *configuration.dropLast(1).toTypedArray())
            send("play", ClientboundSystemChatPacket(Component.literal("after"), false))
        }
        val (status, lines, errors) = run(unfinished, "--type", "system_chat")
        assertEquals(EXIT_UNCOVERED, status)
        assertEquals("undecoded", lines.single().text("type"))
        assertTrue("has not finished" in lines.single().text("error"), lines.single().toString())
        assertTrue(errors.any { "did not decode" in it }, errors.joinToString("\n"))
        assertEquals(0, run(unfinished, "--type", "system_chat", "--partial").status)
    }

    /** @keep Written record by record, so a test places a gap where the writer leaves one only under load. */
    private inner class Recording(val out: ArchiveOutput) {
        private var seq = 0

        fun write(phase: String, packet: Packet<*>, millis: Long = 0) =
            encode(protocol(phase), packet).let { out.frame(seq++, millis, phase, ByteArray(it.readableBytes()).also(it::readBytes)) }
    }

    private fun recording(name: String, script: Recording.() -> Unit): Path = dir.resolve(name + ARCHIVE_SUFFIX).also { file ->
        ArchiveOutput(file, header).use { out ->
            Recording(out).script()
            out.end()
        }
    }

    @Test
    fun `a gap inside a configuration leaves its registries unknown, and a search that could miss a packet fails`() {
        val file = recording("gap") {
            configuration.forEach { write(CONFIGURATION, it) }
            write("play", ClientboundSystemChatPacket(Component.literal("early"), false), millis = 1_000)
            write("play", ClientboundStartConfigurationPacket.INSTANCE, millis = 2_000)
            write(CONFIGURATION, configuration.first(), millis = 2_000)
            out.gap(1, 0)
            configuration.drop(1).forEach { write(CONFIGURATION, it, millis = 2_000) }
            write("play", ClientboundSystemChatPacket(Component.literal("late"), false), millis = 3_000)
        }
        val late = run(file, "--type", "system_chat", "--seconds", "2.5-4")
        assertEquals(EXIT_UNCOVERED, late.status)
        assertTrue("gap or an undecodable frame fell in the configuration" in late.lines.single().text("error"), late.lines.toString())
        val early = run(file, "--type", "system_chat", "--seconds", "0.5-1.5")
        assertEquals(0, early.status, "A gap after the range failed a search before it: ${early.errors}")
        assertEquals("early", early.lines.single().getValue("packet").jsonObject.text("content"))
    }

    @Test
    fun `a tick search fails where a part rolled before the client handled its last frames, in both parts`() {
        val first = session(part = 1) {
            send(CONFIGURATION, *configuration.toTypedArray())
            tick()
            send("play", ClientboundSystemChatPacket(Component.literal("first"), false))
            send("play", ClientboundSystemChatPacket(Component.literal("second"), false))
            tick()
        }
        val second = partFile(first, 2)
        val early = run(first, "--ticks", "1-1")
        assertEquals(EXIT_UNCOVERED, early.status, "A tick search of the part that rolled missed the frame handled after it: ${early.lines}")
        assertTrue(early.errors.any { "next part" in it }, early.errors.joinToString("\n"))
        assertEquals(0, run(first, "--type", "system_chat", "--seconds", "0-60").status, "A search by arrival failed over ticks it does not use")
        val late = run(second, "--ticks", "1-1")
        assertEquals(EXIT_UNCOVERED, late.status, "A tick search of the next part missed the frame whose note it holds: ${late.lines}")
        assertTrue(late.errors.any { "part before" in it }, late.errors.joinToString("\n"))
        assertEquals("second", run(second, "--ticks", "1-1", "--partial").lines.single { it.text("phase") == "play" }.getValue("packet").jsonObject.text("content"))
        assertEquals(0, run(second, "--ticks", "2-9").status)
    }

    @Test
    fun `an entity search fails when a gap before its range could have dropped an entity's spawn`() {
        val file = recording("spawn") {
            configuration.forEach { write(CONFIGURATION, it) }
            write("play", ClientboundSystemChatPacket(Component.literal("early"), false), millis = 1_000)
            out.gap(1, 0)
            write("play", ClientboundSystemChatPacket(Component.literal("after the gap"), false), millis = 1_500)
            write("play", ClientboundSetEntityDataPacket(7, listOf(name)), millis = 3_000)
        }
        val search = run(file, "--entity", "zombie", "--seconds", "2-4")
        assertEquals(EXIT_UNCOVERED, search.status, "An entity search over a range after a gap passed: ${search.lines}")
        assertTrue(search.errors.any { "spawn" in it }, search.errors.joinToString("\n"))
        assertEquals(0, run(file, "--entity", "zombie", "--seconds", "2-4", "--partial").status)
        assertEquals(0, run(file, "--type", "set_entity_data", "--seconds", "2-4").status, "A search without an entity filter failed over spawns it does not need")
    }

    @Test
    fun `an entity search of a later part knows the entities spawned in the parts before it, and fails when one is gone`() {
        val first = session(part = 1) {
            send(CONFIGURATION, *configuration.toTypedArray())
            send("play", zombie())
            send("play", ClientboundSetEntityDataPacket(7, listOf(name)))
            tick()
        }
        val second = partFile(first, 2)
        val (status, lines, errors) = run(second, "--entity", "zombie")
        assertEquals(0, status, errors.joinToString("\n"))
        assertEquals("minecraft:set_entity_data", lines.single().text("type"))
        Files.delete(first)
        val alone = run(second, "--entity", "zombie")
        assertEquals(EXIT_UNCOVERED, alone.status, "An entity search of a part whose earlier part is gone passed: ${alone.lines}")
        assertTrue(alone.errors.any { "part 1" in it }, alone.errors.joinToString("\n"))
    }

    @Test
    fun `a part with no notes reads in a heap smaller than the part`() {
        val file = dir.resolve("big$ARCHIVE_SUFFIX")
        val frame = ByteArray(1 shl 16)
        ArchiveOutput(file, header).use { out ->
            repeat(BIG_PART_MIB * 16) { out.frame(it, it.toLong(), "play", frame) }
            out.end()
        }
        val java = ProcessHandle.current().info().command().orElse("java")
        val process = ProcessBuilder(java, "-Xmx${READER_HEAP_MIB}m", "-cp", System.getProperty("java.class.path"), "io.github.noxaur.dragen.debug.archive.ReadArchiveKt", file.toString(), "--type", "system_chat")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(dir.resolve("big.err").toFile()).start()
        assertEquals(0, process.waitFor(), dir.resolve("big.err").toFile().readText())
        assertTrue("Read ${BIG_PART_MIB * 16} frames" in dir.resolve("big.err").toFile().readText())
    }

    @Test
    fun `a search over an archive cut short fails unless its range ends before the cut`() {
        val whole = standard.readBytes()
        val cut = dir.resolve("cut$ARCHIVE_SUFFIX").apply { writeBytes(whole.copyOf(whole.size - 40)) }
        val search = run(cut, "--grep", "nothing like this")
        assertEquals(EXIT_UNCOVERED, search.status)
        assertTrue(search.errors.any { "ends early" in it || "does not check out" in it }, search.errors.joinToString("\n"))
    }

    @Test
    fun `the command runs in a fresh JVM and exits with what the search covered`() {
        val java = ProcessHandle.current().info().command().orElse("java")
        val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "io.github.noxaur.dragen.debug.archive.ReadArchiveKt", standard.toString(), "--type", "system_chat")
            .redirectErrorStream(false).start()
        val out = process.inputStream.bufferedReader().readLines()
        val err = process.errorStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), err)
        assertEquals(listOf("minecraft:system_chat"), out.map { Json.parseToJsonElement(it).jsonObject.text("type") })
    }

    @Test
    fun `an archive from another Minecraft version is refused, naming both`() {
        val (status, _, errors) = run(session(minecraft = "1.21.5") { send("login", ClientboundLoginCompressionPacket(256)) })
        assertEquals(EXIT_MISMATCH, status)
        assertTrue(errors.any { "1.21.5" in it && SharedConstants.getCurrentVersion().name() in it }, errors.joinToString())
    }

    @Test
    fun `a value that refers back to itself prints as a cycle, not an error`() {
        val list = mutableListOf<Any>("a")
        list.add(list)
        val json = PacketJson(ClientRegistryLayer.createRegistryAccess().compositeAccess()).of(list, limited = true, bytes = false)
        assertEquals("""["a","<a cycle back to ArrayList, not shown>"]""", json.toString())
    }

    private companion object {
        const val BIG_PART_MIB = 256
        const val READER_HEAP_MIB = 128
    }
}
