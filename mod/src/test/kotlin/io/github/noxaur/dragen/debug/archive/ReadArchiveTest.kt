package io.github.noxaur.dragen.debug.archive

import io.netty.buffer.Unpooled
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.minecraft.SharedConstants
import net.minecraft.client.multiplayer.ClientRegistryLayer
import net.minecraft.client.multiplayer.KnownPacksManager
import it.unimi.dsi.fastutil.ints.IntArrayList
import net.minecraft.core.RegistryAccess
import net.minecraft.core.RegistrySynchronization.PackedRegistryEntry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket
import net.minecraft.tags.TagLoader
import net.minecraft.tags.TagNetworkSerialization
import net.minecraft.network.ProtocolInfo
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket
import net.minecraft.network.protocol.configuration.ClientboundRegistryDataPacket
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks
import net.minecraft.network.protocol.configuration.ConfigurationProtocols
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundBundlePacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket
import net.minecraft.network.protocol.game.GameProtocols
import net.minecraft.network.protocol.login.ClientboundLoginCompressionPacket
import net.minecraft.network.protocol.login.LoginProtocols
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.resources.FileToIdConverter
import net.minecraft.resources.RegistryDataLoader
import net.minecraft.server.Bootstrap
import net.minecraft.server.RegistryLayer
import net.minecraft.server.packs.repository.KnownPack
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.phys.Vec3
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ReadArchiveTest {
    private val dir = Files.createTempDirectory("dragen-archive-read")

    init {
        SharedConstants.tryDetectVersion()
        Bootstrap.bootStrap()
    }

    private fun <T : Packet<*>> bytes(protocol: ProtocolInfo<*>, packet: T): ByteArray {
        val buffer = Unpooled.buffer()
        @Suppress("UNCHECKED_CAST")
        (protocol.codec() as net.minecraft.network.codec.StreamCodec<io.netty.buffer.ByteBuf, Packet<*>>).encode(buffer, packet)
        return ByteArray(buffer.readableBytes()).also(buffer::readBytes)
    }

    /** @keep A vanilla server sends a client that shares its core pack each synced entry by id with no data, and tags that name an entry by its place in that list. */
    private fun configuration(): List<Packet<*>> {
        val packs = KnownPacksManager().apply { trySelectingPacks(listOf(KnownPack.vanilla("core"))) }
        return packs.createResourceManager().use { resources ->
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
            synced.map { (key, ids) -> ClientboundRegistryDataPacket(key, ids.map { PackedRegistryEntry(it, Optional.empty()) }) } + ClientboundUpdateTagsPacket(tags)
        }
    }

    private fun archive(minecraft: String = SharedConstants.getCurrentVersion().name()): Path {
        val header = ArchiveHeader(minecraft, SharedConstants.getProtocolVersion(), 0, "test", "localhost", System.currentTimeMillis())
        val file = dir.resolve("test$ARCHIVE_SUFFIX")
        val play = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(ClientRegistryLayer.createRegistryAccess().compositeAccess()))
        val writer = ArchiveWriter(file, header)
        writer.frame("login", bytes(LoginProtocols.CLIENTBOUND, ClientboundLoginCompressionPacket(256)))
        writer.frame("configuration", bytes(ConfigurationProtocols.CLIENTBOUND, ClientboundSelectKnownPacks(listOf(KnownPack.vanilla("core")))))
        configuration().forEach { writer.frame("configuration", bytes(ConfigurationProtocols.CLIENTBOUND, it)) }
        writer.frame("configuration", bytes(ConfigurationProtocols.CLIENTBOUND, ClientboundFinishConfigurationPacket.INSTANCE))
        val chat = writer.frame("play", bytes(play, ClientboundSystemChatPacket(Component.literal("You placed a Summoning Eye!"), false)))
        val name = SynchedEntityData.DataValue(2, EntityDataSerializers.OPTIONAL_COMPONENT, Optional.of<Component>(Component.literal("Eye Keeper")))
        val bundle = ClientboundBundlePacket(
            listOf(
                ClientboundAddEntityPacket(7, UUID(0, 7), 0.0, 64.0, 0.0, 0f, 0f, EntityTypes.ZOMBIE, 0, Vec3.ZERO, 0.0),
                ClientboundSetEntityDataPacket(7, listOf(name)),
            ),
        )
        val seqs = mutableListOf<Int>()
        checkNotNull(play.bundlerInfo()).unbundlePacket(bundle) { seqs += writer.frame("play", bytes(play, it)) }
        val (add, data) = seqs.slice(1..2)
        writer.note(ArchiveRecord.Note(chat, 0, 0))
        writer.note(ArchiveRecord.Note(add, 3, 0))
        writer.note(ArchiveRecord.Note(data, 3, 1))
        writer.close()
        check(writer.awaitClosed(10_000) && writer.failure == null) { "The archive was not written: ${writer.failure}" }
        return file
    }

    private fun read(file: Path, filter: ArchiveFilter = ArchiveFilter()): Pair<List<JsonObject>, ArchiveSummary> {
        val lines = mutableListOf<String>()
        val summary = readArchive(file, filter) { lines += it }
        return lines.map { Json.parseToJsonElement(it).jsonObject } to summary
    }

    private fun JsonObject.type() = getValue("type").jsonPrimitive.content

    @Test
    fun `the reader rebuilds the registries from the configuration frames and decodes every frame`() {
        val file = archive()
        val (lines, summary) = read(file)
        assertEquals(0, summary.failed, "Frames that did not decode: ${lines.filter { it.type() == "undecoded" }}")
        assertTrue(summary.complete)
        assertEquals(summary.frames, lines.size)
        val registries = lines.filter { it.type() == "minecraft:registry_data" }
        assertTrue(registries.size == RegistryDataLoader.SYNCHRONIZED_REGISTRIES.size && registries.all { it.getValue("phase").jsonPrimitive.content == "configuration" })
        val dimensions = registries.single { "minecraft:dimension_type" in it.getValue("packet").jsonObject.getValue("registry").jsonPrimitive.content }
        assertTrue("minecraft:overworld" in dimensions.toString(), "The dimension types were not decoded: $dimensions")
        assertEquals(
            listOf("minecraft:login_compression", "minecraft:select_known_packs"),
            lines.take(2).map { it.type() },
        )
        val played = lines.filter { it.getValue("phase").jsonPrimitive.content == "play" }
        assertEquals(
            listOf("minecraft:system_chat", "minecraft:bundle_delimiter", "minecraft:add_entity", "minecraft:set_entity_data", "minecraft:bundle_delimiter"),
            played.map { it.type() },
        )
        val chat = played.first()
        assertEquals(0, chat.getValue("tick").jsonPrimitive.int)
        assertEquals("You placed a Summoning Eye!", chat.getValue("packet").jsonObject.getValue("content").jsonPrimitive.content)
        assertTrue("tick" !in played[1], "A bundle delimiter, which the client never handles, got a tick")
        assertEquals(listOf(0, 1), played.slice(2..3).map { it.getValue("ordinal").jsonPrimitive.int }, "Each bundle child keeps its own ordinal")
        val values = played[3].getValue("packet").jsonObject.getValue("packedItems").jsonArray
        assertEquals("Eye Keeper", values.single().jsonObject.getValue("value").jsonPrimitive.content)
        assertEquals("minecraft:zombie", played[3].getValue("entity").jsonPrimitive.content)
    }

    @Test
    fun `the filters pick packets by type, entity, tick and text`() {
        val file = archive()
        assertEquals(listOf(3), read(file, ArchiveFilter(types = setOf("set_entity_data"), entity = "zombie", ticks = 3.0..3.0)).first.map { it.getValue("tick").jsonPrimitive.int })
        assertEquals(emptyList(), read(file, ArchiveFilter(types = setOf("set_entity_data"), entity = "minecraft:skeleton")).first)
        assertEquals(listOf("minecraft:add_entity", "minecraft:set_entity_data"), read(file, ArchiveFilter(ticks = 1.0..5.0)).first.map { it.type() })
        assertEquals(listOf("minecraft:system_chat"), read(file, ArchiveFilter(text = "summoning eye")).first.map { it.type() })
        assertEquals(listOf("minecraft:login_compression"), read(file, ArchiveFilter(types = setOf("minecraft:login_compression"), seconds = 0.0..60.0)).first.map { it.type() })
    }

    @Test
    fun `an archive from another Minecraft version is refused, naming both`() {
        val file = archive(minecraft = "1.21.5")
        val error = assertFailsWith<ArchiveMismatchException> { read(file) }
        val running = SharedConstants.getCurrentVersion().name()
        assertTrue("1.21.5" in error.message!! && running in error.message!!, error.message)
    }
}
