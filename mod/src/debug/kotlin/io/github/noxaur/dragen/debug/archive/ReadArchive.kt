package io.github.noxaur.dragen.debug.archive

import io.netty.buffer.Unpooled
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.minecraft.SharedConstants
import net.minecraft.client.multiplayer.ClientRegistryLayer
import net.minecraft.client.multiplayer.KnownPacksManager
import net.minecraft.client.multiplayer.RegistryDataCollector
import net.minecraft.core.Holder
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.ConnectionProtocol
import net.minecraft.network.ProtocolInfo
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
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
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.Bootstrap
import net.minecraft.server.packs.resources.ResourceProvider
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.state.StateHolder
import java.lang.reflect.Modifier
import java.nio.file.Path
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Optional
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.system.exitProcess

private val LOGIN = ConnectionProtocol.LOGIN.id()
private val PLAY = ConnectionProtocol.PLAY.id()

/** @keep The client's own steps from ClientConfigurationPacketListenerImpl, so play frames decode against the registries the game built. */
class FrameDecoder {
    private var registries: RegistryAccess.Frozen = ClientRegistryLayer.createRegistryAccess().compositeAccess()
    private var collector = RegistryDataCollector()
    private var packs: KnownPacksManager? = null
    private var play: ProtocolInfo<*>? = null
    private var unknown = "No configuration finished before this frame, so its registries are unknown."
    private var configuring = false
    private var tainted = false
    private var gapBefore = false

    var json = PacketJson(registries)
        private set

    fun phase(phase: String) {
        configuring = phase == CONFIGURATION
        if (!configuring) return
        collector = RegistryDataCollector()
        packs = null
        play = null
        unknown = "The configuration before this frame has not finished, so its registries are unknown."
        tainted = gapBefore
    }

    fun gap(frames: Int) {
        if (frames == 0) return
        gapBefore = true
        if (configuring) tainted = true
    }

    fun skip() {
        gapBefore = false
    }

    fun decode(frame: ArchiveRecord.Frame): Packet<*> {
        gapBefore = false
        val protocol = when (frame.phase) {
            LOGIN -> LoginProtocols.CLIENTBOUND
            CONFIGURATION -> ConfigurationProtocols.CLIENTBOUND
            PLAY -> play ?: error(unknown)
            else -> error("Frames of the ${frame.phase} phase are not archived.")
        }
        val packet = try {
            val buffer = Unpooled.wrappedBuffer(frame.bytes)
            (protocol.codec().decode(buffer) as Packet<*>).also {
                if (buffer.isReadable) error("${it.type().id()} left ${buffer.readableBytes()} bytes unread.")
            }
        } catch (e: RuntimeException) {
            if (frame.phase == CONFIGURATION) tainted = true
            throw e
        }
        when (packet) {
            is ClientboundSelectKnownPacks -> packs = KnownPacksManager().also { it.trySelectingPacks(packet.knownPacks()) }
            is ClientboundRegistryDataPacket -> collector.appendContents(packet.registry(), packet.entries())
            is ClientboundUpdateTagsPacket -> if (frame.phase == CONFIGURATION) collector.appendTags(packet.tags)
            is ClientboundFinishConfigurationPacket -> finish()
            else -> {}
        }
        return packet
    }

    private fun finish() {
        if (tainted) {
            unknown = "A gap or an undecodable frame fell in the configuration before this frame, so its registries are unknown."
            return
        }
        try {
            registries = packs?.createResourceManager()?.use { collector.collectGameRegistries(it, registries, false) }
                ?: collector.collectGameRegistries(ResourceProvider.EMPTY, registries, false)
            play = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(registries))
            json = PacketJson(registries)
        } catch (e: RuntimeException) {
            unknown = "Rebuilding the registries of the configuration before this frame failed, so they are unknown: ${causes(e)}"
        }
    }
}

private fun causes(error: Throwable) = generateSequence(error) { it.cause }.joinToString(" <- ")

/** @keep Built on first use, because the game's protocol tables need Minecraft bootstrapped, which main does first. */
private val TYPES by lazy {
    mapOf(
        LOGIN to LoginProtocols.CLIENTBOUND_TEMPLATE.details(),
        CONFIGURATION to ConfigurationProtocols.CLIENTBOUND_TEMPLATE.details(),
        PLAY to GameProtocols.CLIENTBOUND_TEMPLATE.details(),
    ).mapValues { (_, details) -> HashMap<Int, String>().also { types -> details.listPackets { type, id -> types[id] = type.id().toString() } } }
}

private const val VARINT_BITS = 7
private const val VARINT_MORE = 0x80

fun typeOf(frame: ArchiveRecord.Frame): String? {
    var id = 0
    for ((at, byte) in frame.bytes.take(5).withIndex()) {
        id = id or ((byte.toInt() and (VARINT_MORE - 1)) shl (VARINT_BITS * at))
        if (byte.toInt() and VARINT_MORE == 0) return TYPES[frame.phase]?.get(id)
    }
    return null
}

data class ArchiveFilter(
    val types: Set<String> = emptySet(),
    val ticks: ClosedFloatingPointRange<Double>? = null,
    val seconds: ClosedFloatingPointRange<Double>? = null,
    val text: String? = null,
    val entity: String? = null,
    val bytes: Boolean = false,
) {
    fun wants(type: String) = types.isEmpty() || type in types || type.substringAfter(':') in types

    fun inTime(millis: Long, tick: Int?) =
        (seconds == null || millis / 1000.0 in seconds) && (ticks == null || tick != null && tick.toDouble() in ticks)

    fun overlaps(millis: ClosedRange<Long>, ticks: ClosedRange<Int>): Boolean =
        (seconds == null || millis.start / 1000.0 <= seconds.endInclusive && millis.endInclusive / 1000.0 >= seconds.start) &&
            (this.ticks == null || ticks.start <= this.ticks.endInclusive && ticks.endInclusive >= this.ticks.start)

    fun matches(entity: String?) = this.entity == null || entity == this.entity || entity?.substringAfter(':') == this.entity
}

data class ArchiveSummary(val frames: Int, val printed: Int, val uncovered: List<String>, val complete: Boolean)

private val ENTITY_PACKET = Regex("Entity|Animat")
private val ENTITY_STATE = setOf("minecraft:add_entity", "minecraft:login", "minecraft:remove_entities")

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

    fun id(packet: Packet<*>): Int? {
        val type = packet.javaClass
        val field = generateSequence<Class<*>>(type) { it.superclass }.flatMap { it.declaredFields.asSequence() }
            .firstOrNull { !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType && (it.name in setOf("entityId", "entity") || it.name == "id" && ENTITY_PACKET.containsMatchIn(type.simpleName)) }
            ?: return null
        return field.apply { isAccessible = true }.getInt(packet)
    }

    fun type(id: Int): String? = types[id]

    fun forget(packet: Packet<*>) {
        if (packet is ClientboundRemoveEntitiesPacket) packet.entityIds.forEach { types.remove(it) }
    }
}

/** @keep A part after the first opens mid-session, so an entity search learns the entities alive then from the parts before it, and returns why
 * it could not learn them all, as when a part is gone or lost frames. */
private fun earlier(file: Path, part: Int, entities: Entities): String? {
    val first = firstPart(file, part)
    for (at in 1 until part) {
        val path = partFile(first, at)
        if (!path.exists()) return "part $at of this session, ${path.name}, is gone"
        ArchiveReader(path).use { reader ->
            val decoder = FrameDecoder()
            for (record in reader.records()) {
                when (record) {
                    is ArchiveRecord.Phase -> decoder.phase(record.phase)
                    is ArchiveRecord.Gap -> if (record.frames > 0) return "a gap in part $at dropped ${record.frames} frames"
                    is ArchiveRecord.Frame -> if (record.phase == PLAY && typeOf(record) !in ENTITY_STATE) {
                        decoder.skip()
                    } else {
                        val packet = try {
                            decoder.decode(record)
                        } catch (e: RuntimeException) {
                            if (record.phase == PLAY) return "frame ${record.seq} in part $at did not decode: ${causes(e)}"
                            continue
                        }
                        entities.see(packet, decoder.json)
                        entities.forget(packet)
                    }
                    else -> {}
                }
            }
            if (!reader.complete) return "part $at ${reader.problem}"
        }
    }
    return null
}

/** @keep A gap lies between the frames around it, and only once both are read is it known whether it falls in a search's range. */
private class OpenGap(val text: String, val fromMillis: Long, val fromTick: Int?, val notesOnly: Boolean) {
    var toMillis: Long? = null
    var toTick: Int? = null
}

/** @keep Frames, and the notes after them, are each written in the order the frames came, so a second pass over the same part reads the notes
 * beside the frames and joins each frame to its note while it holds one of each, however long the part. A note whose frame is not in the part
 * belongs to a frame of the part before, which rolled before the client handled it. */
private class Search(
    private val filter: ArchiveFilter,
    private val carried: Int,
    private val entities: Entities,
    private var missing: String?,
    private val print: (String) -> Unit,
) {
    private val decoder = FrameDecoder()
    private val open = mutableListOf<OpenGap>()
    private var unclassified = 0
    private var orphans = 0
    private var orphanTicks = Int.MAX_VALUE..Int.MIN_VALUE
    val uncovered = mutableListOf<String>()
    var frames = 0
    var printed = 0
    var lastMillis = 0L
    var lastTick: Int? = null

    fun run(records: Sequence<ArchiveRecord>, notes: Sequence<ArchiveRecord>) {
        val later = notes.filterIsInstance<ArchiveRecord.Note>().iterator()
        var next: ArchiveRecord.Note? = null
        fun noteOf(seq: Int): ArchiveRecord.Note? {
            while (true) {
                val note = next ?: (if (later.hasNext()) later.next() else return null)
                next = note.takeIf { it.seq > seq }
                when {
                    note.seq > seq -> return null
                    note.seq == seq -> return note
                    else -> orphan(note)
                }
            }
        }
        for (record in records) take(record) { noteOf(it) }
        next?.let(::orphan)
        later.forEach(::orphan)
    }

    private fun orphan(note: ArchiveRecord.Note) {
        orphans++
        orphanTicks = minOf(orphanTicks.first, note.tick)..maxOf(orphanTicks.last, note.tick)
    }

    fun end(problem: String?) {
        open.forEach(::settle)
        if (orphans > 0 && filter.ticks != null && filter.overlaps(Long.MIN_VALUE..Long.MAX_VALUE, orphanTicks)) {
            uncovered += "$orphans packets handled at ticks ${orphanTicks.first}-${orphanTicks.last} arrived in the part before this one, so search that part for them too."
        }
        if (unclassified > 0) {
            uncovered += "$unclassified packets in the range name an entity whose spawn the archive lacks, because $missing, so --entity ${filter.entity} may have missed them."
        }
        val past = filter.seconds?.let { lastMillis / 1000.0 > it.endInclusive } == true ||
            filter.ticks?.let { range -> lastTick?.let { it > range.endInclusive } } == true
        if (problem != null && !past) uncovered += "The archive $problem."
    }

    private fun settle(gap: OpenGap) {
        val millis = gap.fromMillis..(gap.toMillis ?: Long.MAX_VALUE)
        val ticks = (gap.fromTick ?: Int.MIN_VALUE)..(gap.toTick ?: Int.MAX_VALUE)
        if (gap.notesOnly && filter.ticks == null) return
        if (filter.overlaps(millis, ticks)) uncovered += gap.text
    }

    private fun take(record: ArchiveRecord, noteOf: (Int) -> ArchiveRecord.Note?) {
        when (record) {
            is ArchiveRecord.Phase -> decoder.phase(record.phase)
            is ArchiveRecord.Gap -> {
                decoder.gap(record.frames)
                val text = "A gap after ${lastMillis / 1000.0} s dropped ${record.frames} frames and ${record.notes} notes."
                open += OpenGap(text, lastMillis, lastTick, record.frames == 0)
                if (record.frames > 0) missing = missing ?: "a gap after ${lastMillis / 1000.0} s dropped ${record.frames} frames"
            }
            ArchiveRecord.Rolled -> {
                val from = lastTick?.let { " from tick $it on" }.orEmpty()
                open += OpenGap("This part rolled into the next part before the client handled all its frames, so ticks$from may be in the next part.", lastMillis, lastTick, notesOnly = true)
            }
            is ArchiveRecord.Frame -> {
                val note = noteOf(record.seq)
                frame(record, note?.tick)?.let { line ->
                    if (note != null) line["tick"] = JsonPrimitive(note.tick)
                    if (note != null) line["ordinal"] = JsonPrimitive(note.ordinal)
                    printed++
                    print(JsonObject(line).toString())
                }
            }
            is ArchiveRecord.Note -> {}
        }
    }

    private fun frame(frame: ArchiveRecord.Frame, tick: Int?): MutableMap<String, JsonElement>? {
        frames++
        lastMillis = frame.millis
        if (tick != null) lastTick = tick
        open.removeAll { gap ->
            if (gap.toMillis == null) gap.toMillis = frame.millis
            if (tick != null && gap.toTick == null) gap.toTick = tick
            (gap.toTick != null).also { if (it) settle(gap) }
        }
        val type = typeOf(frame)
        val wanted = filter.inTime(frame.millis, tick) && (type == null || filter.wants(type))
        if (!wanted && frame.phase == PLAY && !(filter.entity != null && type in ENTITY_STATE)) return null.also { decoder.skip() }
        val line = linkedMapOf<String, JsonElement>("seq" to JsonPrimitive(frame.seq), "ms" to JsonPrimitive(frame.millis), "phase" to JsonPrimitive(frame.phase))
        if (frames <= carried) line["carried"] = JsonPrimitive(true)
        val packet = try {
            decoder.decode(frame)
        } catch (e: RuntimeException) {
            if (type in ENTITY_STATE) missing = missing ?: "frame ${frame.seq} ($type) did not decode"
            if (!wanted) return null
            uncovered += "Frame ${frame.seq} (${type ?: "unknown type"}) did not decode: ${causes(e)}"
            if (filter.text != null || filter.entity != null) return null
            line["type"] = JsonPrimitive("undecoded")
            line["error"] = JsonPrimitive(causes(e))
            line["bytes"] = JsonPrimitive(frame.bytes.size)
            return line
        }
        entities.see(packet, decoder.json)
        val id = entities.id(packet)
        val entity = id?.let(entities::type)
        entities.forget(packet)
        if (!wanted) return null
        if (filter.entity != null && id != null && entity == null && missing != null) return null.also { unclassified++ }
        if (!filter.matches(entity)) return null
        if (filter.text != null && !decoder.json.of(packet, limited = false, bytes = filter.bytes).toString().contains(filter.text, ignoreCase = true)) return null
        line["type"] = JsonPrimitive(packet.type().id().toString())
        entity?.let { line["entity"] = JsonPrimitive(it) }
        line["packet"] = decoder.json.of(packet, limited = true, bytes = filter.bytes)
        return line
    }
}

fun readArchive(file: Path, filter: ArchiveFilter, print: (String) -> Unit): ArchiveSummary {
    SharedConstants.tryDetectVersion()
    Bootstrap.bootStrap()
    return ArchiveReader(file).use { reader ->
        reader.header.mismatch(SharedConstants.getCurrentVersion().name(), SharedConstants.getProtocolVersion())?.let { throw ArchiveMismatchException(it) }
        val entities = Entities()
        val missing = if (filter.entity != null) earlier(file, reader.header.part, entities) else null
        val search = Search(filter, reader.header.carried, entities, missing, print)
        ArchiveReader(file).use { notes -> search.run(reader.records(), notes.records()) }
        search.end(reader.problem)
        ArchiveSummary(search.frames, search.printed, search.uncovered, reader.complete)
    }
}

class ArchiveMismatchException(message: String) : IllegalStateException(message)

private const val USAGE = "readArchive --args=\"<archive>.packets.gz [--type a,b] [--ticks 100-200] [--seconds 0-60] [--entity zombie] [--grep text] [--bytes] [--partial]\""
private val VALUED = setOf("--type", "--ticks", "--seconds", "--entity", "--grep")
private val FLAGS = setOf("--bytes", "--partial")
const val EXIT_MISMATCH = 2
const val EXIT_UNCOVERED = 3

private fun range(text: String) = text.split('-', limit = 2).let { (from, to) -> from.toDouble()..to.toDouble() }

fun readArchiveCommand(args: List<String>, out: (String) -> Unit, err: (String) -> Unit): Int {
    val file = args.firstOrNull() ?: return 1.also { err("Name an archive: $USAGE") }
    val options = mutableMapOf<String, String>()
    val rest = args.drop(1).iterator()
    for (flag in rest) {
        when {
            flag in FLAGS -> options[flag] = ""
            flag in VALUED && rest.hasNext() -> options[flag] = rest.next()
            else -> return 1.also { err("Unknown or incomplete option $flag. $USAGE") }
        }
    }
    val filter = ArchiveFilter(
        types = options["--type"]?.split(',')?.toSet().orEmpty(),
        ticks = options["--ticks"]?.let(::range),
        seconds = options["--seconds"]?.let(::range),
        text = options["--grep"],
        entity = options["--entity"],
        bytes = "--bytes" in options,
    )
    val summary = try {
        readArchive(Path.of(file), filter, out)
    } catch (e: ArchiveMismatchException) {
        return EXIT_MISMATCH.also { err(e.message.orEmpty()) }
    }
    err("Read ${summary.frames} frames and printed ${summary.printed}.")
    if (summary.uncovered.isEmpty()) return 0
    summary.uncovered.forEach(err)
    if ("--partial" in options) return 0
    err("So the search may have missed packets in its range. Pass --partial to accept that.")
    return EXIT_UNCOVERED
}

fun main(args: Array<String>) {
    val out = System.out.bufferedWriter()
    val status = try {
        readArchiveCommand(args.toList(), { out.write(it); out.newLine() }, System.err::println)
    } finally {
        out.flush()
    }
    exitProcess(status)
}

/** @keep A packet's fields, read by reflection so every packet type prints without a writer of its own. */
class PacketJson(registries: RegistryAccess) {
    private val names = IdentityHashMap<Any, String>().apply {
        val all = BuiltInRegistries.REGISTRY.asSequence() + registries.registries().map { it.value() }.toList()
        all.forEach { registry -> registry.entrySet().forEach { (key, value) -> putIfAbsent(value, key.identifier().toString()) } }
    }

    fun name(value: Any): String = names[value] ?: value.toString()

    fun of(value: Any?, limited: Boolean, bytes: Boolean): JsonElement =
        Render(limited, bytes).of(value, 0)

    private inner class Render(private val limited: Boolean, private val bytes: Boolean) {
        private val path: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())
        private val items = if (limited) LIMITED_ITEMS else Int.MAX_VALUE
        private val depth = if (limited) LIMITED_DEPTH else FULL_DEPTH

        fun of(value: Any?, level: Int): JsonElement = when {
            value == null -> JsonNull
            value is String -> JsonPrimitive(value)
            value is Number -> JsonPrimitive(value)
            value is Boolean -> JsonPrimitive(value)
            value is Char -> JsonPrimitive(value.toString())
            value is Enum<*> -> JsonPrimitive(value.name.lowercase())
            names[value] != null -> JsonPrimitive(names[value])
            value is Component -> JsonPrimitive(value.string)
            value is Holder<*> -> value.unwrapKey().map<JsonElement> { JsonPrimitive(it.identifier().toString()) }.orElseGet { of(value.value(), level + 1) }
            value is Optional<*> -> of(value.orElse(null), level)
            value is ByteArray -> JsonPrimitive(if (bytes) value.toHexString() else "<${value.size} bytes, which --bytes prints>")
            value is StateHolder<*, *> || value is ResourceKey<*> || value is Identifier -> JsonPrimitive(value.toString())
            PLAIN.any { value.javaClass.name.startsWith(it) } && value !is Map<*, *> && value !is Iterable<*> -> JsonPrimitive(value.toString())
            value in path -> JsonPrimitive("<a cycle back to ${value.javaClass.simpleName}, not shown>")
            level > depth -> JsonPrimitive("<${value.javaClass.simpleName} deeper than $depth levels, not shown>")
            else -> {
                path += value
                nested(value, level).also { path -= value }
            }
        }

        private fun nested(value: Any, level: Int): JsonElement = when (value) {
            is ItemStack -> if (value.isEmpty) {
                JsonNull
            } else {
                buildJsonObject {
                    put("item", name(value.item))
                    put("count", value.count)
                    put("components", of(value.componentsPatch, level + 1))
                }
            }
            is SynchedEntityData.DataValue<*> -> buildJsonObject {
                put("index", value.id())
                put("value", of(value.value(), level + 1))
            }
            is Map<*, *> -> {
                val shown = value.entries.take(items).associate { (key, item) -> text(of(key, level + 1)) to of(item, level + 1) }
                JsonObject(if (value.size > items) shown + ("…" to JsonPrimitive("${value.size - items} more entries, not shown")) else shown)
            }
            is Iterable<*> -> list(value.asSequence(), level)
            else -> if (value.javaClass.isArray) {
                list((0 until java.lang.reflect.Array.getLength(value)).asSequence().map { java.lang.reflect.Array.get(value, it) }, level)
            } else {
                fields(value, level)
            }
        }

        private fun list(values: Sequence<Any?>, level: Int): JsonElement {
            val shown = mutableListOf<JsonElement>()
            var more = 0
            for (item in values) if (shown.size < items) shown += of(item, level + 1) else more++
            if (more > 0) shown += JsonPrimitive("$more more items, not shown")
            return JsonArray(shown)
        }

        private fun fields(value: Any, level: Int): JsonElement {
            val fields = generateSequence<Class<*>>(value.javaClass) { it.superclass }.takeWhile { it != Any::class.java && it != Record::class.java }
                .flatMap { it.declaredFields.asSequence() }.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }.toList()
            return runCatching {
                JsonObject(fields.associate { field -> field.name to of(field.apply { isAccessible = true }.get(value), level + 1) })
            }.getOrElse { JsonPrimitive(value.toString()) }
        }
    }

    private fun text(json: JsonElement) = (json as? JsonPrimitive)?.content ?: json.toString()

    private companion object {
        const val LIMITED_ITEMS = 2_000
        const val LIMITED_DEPTH = 12
        const val FULL_DEPTH = 64
        val PLAIN = listOf("java.", "javax.", "kotlin.", "sun.", "jdk.", "io.netty.", "com.mojang.datafixers.", "com.google.")
    }
}
