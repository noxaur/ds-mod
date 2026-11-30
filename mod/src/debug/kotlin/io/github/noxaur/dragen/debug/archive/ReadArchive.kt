package io.github.noxaur.dragen.debug.archive

import io.netty.buffer.Unpooled
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.minecraft.SharedConstants
import net.minecraft.client.multiplayer.ClientRegistryLayer
import net.minecraft.client.multiplayer.KnownPacksManager
import net.minecraft.client.multiplayer.RegistryDataCollector
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.ConnectionProtocol
import net.minecraft.network.ProtocolInfo
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket
import net.minecraft.network.protocol.configuration.ClientboundRegistryDataPacket
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks
import net.minecraft.network.protocol.configuration.ConfigurationProtocols
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundLoginPacket
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.network.protocol.game.GameProtocols
import net.minecraft.network.protocol.login.LoginProtocols
import net.minecraft.server.Bootstrap
import net.minecraft.server.packs.resources.ResourceProvider
import java.lang.reflect.Modifier
import java.nio.file.Path

/** @keep The client's own steps from ClientConfigurationPacketListenerImpl, so play frames decode against the registries the game built. */
class FrameDecoder {
    private var registries: RegistryAccess.Frozen = ClientRegistryLayer.createRegistryAccess().compositeAccess()
    private var collector = RegistryDataCollector()
    private var packs: KnownPacksManager? = null
    private var play: ProtocolInfo<*>? = null

    var json = PacketJson(registries)
        private set

    fun phase(phase: String) {
        if (phase == ConnectionProtocol.CONFIGURATION.id()) {
            collector = RegistryDataCollector()
            packs = null
        }
    }

    fun decode(frame: ArchiveRecord.Frame): Packet<*> {
        val protocol = when (frame.phase) {
            ConnectionProtocol.LOGIN.id() -> LoginProtocols.CLIENTBOUND
            ConnectionProtocol.CONFIGURATION.id() -> ConfigurationProtocols.CLIENTBOUND
            ConnectionProtocol.PLAY.id() -> play ?: error("A play frame came before the configuration finished.")
            else -> error("Frames of the ${frame.phase} phase are not archived.")
        }
        val buffer = Unpooled.wrappedBuffer(frame.bytes)
        val packet = protocol.codec().decode(buffer) as Packet<*>
        if (buffer.isReadable) error("${packet.type().id()} left ${buffer.readableBytes()} bytes unread.")
        when (packet) {
            is ClientboundSelectKnownPacks -> packs = KnownPacksManager().also { it.trySelectingPacks(packet.knownPacks()) }
            is ClientboundRegistryDataPacket -> collector.appendContents(packet.registry(), packet.entries())
            is ClientboundUpdateTagsPacket -> if (frame.phase == ConnectionProtocol.CONFIGURATION.id()) collector.appendTags(packet.tags)
            is ClientboundFinishConfigurationPacket -> {
                registries = packs?.createResourceManager()?.use { collector.collectGameRegistries(it, registries, false) }
                    ?: collector.collectGameRegistries(ResourceProvider.EMPTY, registries, false)
                play = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(registries))
                json = PacketJson(registries)
            }
            else -> {}
        }
        return packet
    }
}

data class ArchiveFilter(
    val types: Set<String> = emptySet(),
    val ticks: ClosedFloatingPointRange<Double>? = null,
    val seconds: ClosedFloatingPointRange<Double>? = null,
    val text: String? = null,
    val entity: String? = null,
) {
    fun wants(type: String) = types.isEmpty() || type in types || type.substringAfter(':') in types
}

data class ArchiveSummary(val frames: Int, val printed: Int, val failed: Int, val gaps: List<ArchiveRecord.Gap>, val complete: Boolean)

private val ENTITY_PACKET = Regex("Entity|Animat")

/** @keep Entity packets carry only an id, so the type an agent filters by comes from the packet that added the entity. */
private class Entities {
    private val types = HashMap<Int, String>()

    fun see(packet: Packet<*>, json: PacketJson) {
        when (packet) {
            is ClientboundAddEntityPacket -> types[packet.id] = json.name(packet.type)
            is ClientboundLoginPacket -> types[packet.playerId] = "minecraft:player"
            else -> {}
        }
    }

    fun of(packet: Packet<*>): String? {
        val type = packet.javaClass
        val field = generateSequence<Class<*>>(type) { it.superclass }.flatMap { it.declaredFields.asSequence() }
            .firstOrNull { !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType && (it.name in setOf("entityId", "entity") || it.name == "id" && ENTITY_PACKET.containsMatchIn(type.simpleName)) }
            ?: return null
        return types[field.apply { isAccessible = true }.getInt(packet)]
    }

    fun forget(packet: Packet<*>) {
        if (packet is ClientboundRemoveEntitiesPacket) packet.entityIds.forEach { types.remove(it) }
    }
}

fun readArchive(file: Path, filter: ArchiveFilter, print: (String) -> Unit): ArchiveSummary {
    SharedConstants.tryDetectVersion()
    Bootstrap.bootStrap()
    val running = SharedConstants.getCurrentVersion()
    val notes = HashMap<Int, ArchiveRecord.Note>()
    val gaps = mutableListOf<ArchiveRecord.Gap>()
    ArchiveReader(file).use { reader ->
        reader.header.mismatch(running.name(), SharedConstants.getProtocolVersion())?.let { throw ArchiveMismatchException(it) }
        reader.records().forEach { record ->
            when (record) {
                is ArchiveRecord.Note -> notes[record.seq] = record
                is ArchiveRecord.Gap -> gaps += record
                else -> {}
            }
        }
    }
    val decoder = FrameDecoder()
    val entities = Entities()
    var frames = 0
    var printed = 0
    var failed = 0
    val complete = ArchiveReader(file).use { reader ->
        reader.records().forEach { record ->
            if (record is ArchiveRecord.Phase) decoder.phase(record.phase)
            if (record !is ArchiveRecord.Frame) return@forEach
            frames++
            val note = notes[record.seq]
            val line = buildJsonObject {
                put("seq", record.seq)
                put("ms", record.millis)
                note?.let {
                    put("tick", it.tick)
                    put("ordinal", it.ordinal)
                }
                put("phase", record.phase)
                val packet = runCatching { decoder.decode(record) }.onFailure {
                    failed++
                    put("type", "undecoded")
                    put("error", generateSequence(it) { e -> e.cause }.joinToString(" <- "))
                    put("bytes", record.bytes.size)
                }.getOrNull() ?: return@buildJsonObject
                entities.see(packet, decoder.json)
                put("type", packet.type().id().toString())
                entities.of(packet)?.let { put("entity", it) }
                put("packet", decoder.json.of(packet))
                entities.forget(packet)
            }
            if (shown(line, record, note, filter)) {
                printed++
                print(line.toString())
            }
        }
        reader.complete
    }
    return ArchiveSummary(frames, printed, failed, gaps, complete)
}

private fun shown(line: JsonObject, frame: ArchiveRecord.Frame, note: ArchiveRecord.Note?, filter: ArchiveFilter): Boolean {
    val type = (line["type"] as JsonPrimitive).content
    if (!filter.wants(type)) return false
    if (filter.ticks != null && (note == null || note.tick.toDouble() !in filter.ticks)) return false
    if (filter.seconds != null && frame.millis / 1000.0 !in filter.seconds) return false
    if (filter.entity != null && (line["entity"] as? JsonPrimitive)?.content.let { it != filter.entity && it?.substringAfter(':') != filter.entity }) return false
    return filter.text == null || line.toString().contains(filter.text, ignoreCase = true)
}

class ArchiveMismatchException(message: String) : IllegalStateException(message)

private fun range(text: String) = text.split('-', limit = 2).let { (from, to) -> from.toDouble()..to.toDouble() }

fun main(args: Array<String>) {
    require(args.isNotEmpty()) { "Name an archive: readArchive --args=\"run/dragen/archives/<file>.packets.gz [--type a,b] [--ticks 100-200] [--seconds 0-60] [--entity zombie] [--grep text]\"" }
    val options = args.drop(1).chunked(2).associate { (flag, value) -> flag to value }
    val unknown = options.keys - setOf("--type", "--ticks", "--seconds", "--entity", "--grep")
    require(unknown.isEmpty()) { "Unknown options $unknown. The reader takes --type, --ticks, --seconds, --entity and --grep." }
    val filter = ArchiveFilter(
        types = options["--type"]?.split(',')?.toSet().orEmpty(),
        ticks = options["--ticks"]?.let(::range),
        seconds = options["--seconds"]?.let(::range),
        text = options["--grep"],
        entity = options["--entity"],
    )
    val out = System.out.bufferedWriter()
    val summary = try {
        readArchive(Path.of(args[0]), filter) { out.write(it); out.newLine() }
    } catch (e: ArchiveMismatchException) {
        System.err.println(e.message)
        kotlin.system.exitProcess(2)
    } finally {
        out.flush()
    }
    System.err.println(
        "Read ${summary.frames} frames, printed ${summary.printed}, ${summary.failed} did not decode." +
            summary.gaps.joinToString("") { " A gap dropped ${it.frames} frames and ${it.notes} notes." } +
            if (summary.complete) "" else " The archive ends early, as when the game stopped without closing it.",
    )
}

/** @keep A packet's fields, read by reflection so every packet type prints without a writer of its own. */
class PacketJson(registries: RegistryAccess) {
    private val names = java.util.IdentityHashMap<Any, String>().apply {
        val all = BuiltInRegistries.REGISTRY.asSequence() + registries.registries().map { it.value() }.toList()
        all.forEach { registry -> registry.entrySet().forEach { (key, value) -> putIfAbsent(value, key.identifier().toString()) } }
    }

    fun name(value: Any): String = names[value] ?: value.toString()

    fun of(value: Any?): JsonElement = of(value, 0, java.util.Collections.newSetFromMap(java.util.IdentityHashMap()))

    private fun of(value: Any?, depth: Int, path: MutableSet<Any>): JsonElement = when {
        value == null -> kotlinx.serialization.json.JsonNull
        value is String -> JsonPrimitive(value)
        value is Number -> JsonPrimitive(value)
        value is Boolean -> JsonPrimitive(value)
        value is Char -> JsonPrimitive(value.toString())
        value is Enum<*> -> JsonPrimitive(value.name.lowercase())
        names[value] != null -> JsonPrimitive(names[value])
        value is net.minecraft.network.chat.Component -> JsonPrimitive(value.string)
        value is net.minecraft.core.Holder<*> -> value.unwrapKey().map<JsonElement> { JsonPrimitive(it.identifier().toString()) }.orElseGet { of(value.value(), depth + 1, path) }
        value is java.util.Optional<*> -> of(value.orElse(null), depth, path)
        value is ByteArray -> JsonPrimitive("${value.size} bytes")
        value is net.minecraft.world.item.ItemStack -> if (value.isEmpty) {
            kotlinx.serialization.json.JsonNull
        } else {
            buildJsonObject {
                put("item", name(value.item))
                put("count", value.count)
                put("components", of(value.componentsPatch, depth + 1, path))
            }
        }
        value is net.minecraft.network.syncher.SynchedEntityData.DataValue<*> -> buildJsonObject {
            put("index", value.id())
            put("value", of(value.value(), depth + 1, path))
        }
        value is Map<*, *> -> JsonObject(value.entries.take(MAX_ITEMS).associate { (key, item) -> text(of(key, depth + 1, path)) to of(item, depth + 1, path) })
        value is Iterable<*> -> kotlinx.serialization.json.JsonArray(value.asSequence().take(MAX_ITEMS).map { of(it, depth + 1, path) }.toList())
        value.javaClass.isArray -> kotlinx.serialization.json.JsonArray((0 until minOf(java.lang.reflect.Array.getLength(value), MAX_ITEMS)).map { of(java.lang.reflect.Array.get(value, it), depth + 1, path) })
        depth > MAX_DEPTH || value in path || PLAIN.any { value.javaClass.name.startsWith(it) } || value is net.minecraft.world.level.block.state.StateHolder<*, *> ||
            value is net.minecraft.resources.ResourceKey<*> || value is net.minecraft.resources.Identifier -> JsonPrimitive(value.toString())
        else -> fields(value, depth, path)
    }

    private fun fields(value: Any, depth: Int, path: MutableSet<Any>): JsonElement {
        path += value
        val fields = generateSequence<Class<*>>(value.javaClass) { it.superclass }.takeWhile { it != Any::class.java && it != Record::class.java }
            .flatMap { it.declaredFields.asSequence() }.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }.toList()
        val json = runCatching {
            JsonObject(fields.associate { field -> field.name to of(field.apply { isAccessible = true }.get(value), depth + 1, path) })
        }.getOrElse { JsonPrimitive(value.toString()) }
        path -= value
        return json
    }

    private fun text(json: JsonElement) = (json as? JsonPrimitive)?.content ?: json.toString()

    private companion object {
        const val MAX_ITEMS = 2_000
        const val MAX_DEPTH = 12
        val PLAIN = listOf("java.", "javax.", "kotlin.", "sun.", "jdk.", "io.netty.", "com.mojang.datafixers.", "com.google.")
    }
}
