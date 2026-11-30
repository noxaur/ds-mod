@file:UseSerializers(AreaJson::class, EntityJson::class, BarJson::class)

package io.github.noxaur.dragen.core.capture

import io.github.noxaur.dragen.api.Box
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.feed.SeenBossBar
import io.github.noxaur.dragen.api.feed.SeenEntity
import io.github.noxaur.dragen.api.feed.SeenPart
import io.github.noxaur.dragen.api.feed.Watch
import io.github.noxaur.dragen.api.world.BlockArea
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonPrimitive

/** @keep A line of the feed journal, typed `feed.<observation>`. Each kind is one class here, so the encoding and the strict
 * decoding are generated from it, and the redactor and the replay each handle every kind or do not compile. */
@Serializable
sealed interface JournalRecord {
    // @keep `fedBefore`: the feeds were handed something before this journal began, which it does not hold, so what the API read from the world is not all here until the world next changes.
    @Serializable
    @SerialName("feed.journal")
    class Opened(val format: Int, val fedBefore: Boolean) : JournalRecord

    // @keep What each area of the API watched, by its name, written whenever one changes, so a journal says what its filtered records cover. An area that watched nothing is left out.
    @Serializable
    @SerialName("feed.watch")
    class Watched(val watching: Map<String, Wants>) : JournalRecord {
        fun by(): Map<String, Watch> = watching.mapValues { (_, wants) -> Watch(wants.blocks.toSet(), wants.areas, wants.entities.toSet()) }
    }

    @Serializable
    class Wants(val blocks: List<String>, val areas: List<BlockArea>, val entities: List<String>)

    companion object {
        const val FORMAT = 1

        fun watched(by: Map<String, Watch>) =
            Watched(by.filterValues { it != Watch.NOTHING }.mapValues { (_, watch) -> Wants(watch.blocks.toList(), watch.areas, watch.entities.toList()) })
    }

    // @keep The tick before this one, again `ticks` times, its client tick and each game time in it one higher each time. A cut writes it for a run of ticks that differ in nothing else.
    @Serializable
    @SerialName("feed.repeat")
    class Repeat(val ticks: Int) : JournalRecord

}

/** @keep One call the edge made on the API's feeds, with what it handed. */
@Serializable
sealed interface Observation : JournalRecord {
    @Serializable
    @SerialName("feed.clock.time")
    class Time(val gameTime: Long) : Observation

    @Serializable
    @SerialName("feed.clock.tick")
    class ClockTick(val gameTime: Long) : Observation

    @Serializable
    @SerialName("feed.clock.clear")
    object Clear : Observation

    @Serializable
    @SerialName("feed.block")
    class Block(val x: Int, val y: Int, val z: Int, val state: String) : Observation

    @Serializable
    @SerialName("feed.chat")
    class Chat(val text: String) : Observation

    @Serializable
    @SerialName("feed.self")
    class Self(val name: String) : Observation

    @Serializable
    @SerialName("feed.tablist")
    class TabList(val rows: List<String>) : Observation

    @Serializable
    @SerialName("feed.sidebar")
    class Sidebar(val lines: List<String>) : Observation

    @Serializable
    @SerialName("feed.bossbars")
    class BossBars(val bars: List<SeenBossBar>) : Observation

    @Serializable
    @SerialName("feed.entities")
    class Entities(val seen: List<SeenEntity>) : Observation

    @Serializable
    @SerialName("feed.tick")
    object Tick : Observation

    @Serializable
    @SerialName("feed.forget")
    class Forget(val area: BlockArea) : Observation

    @Serializable
    @SerialName("feed.world")
    object World : Observation
}

/** @keep The API's own values carry no serializer, since its source set has nothing in reach, so each is written as a shape
 * of plain fields that reads back strictly. */
private open class Via<A, S>(name: String, private val shape: KSerializer<S>, private val to: (A) -> S, private val from: (S) -> A) : KSerializer<A> {
    override val descriptor: SerialDescriptor = SerialDescriptor(name, shape.descriptor)

    override fun serialize(encoder: Encoder, value: A) = encoder.encodeSerializableValue(shape, to(value))

    override fun deserialize(decoder: Decoder): A = from(decoder.decodeSerializableValue(shape))
}

private fun <T> six(values: List<T>) = values.also { if (it.size != 6) throw SerializationException("A box or an area is six numbers, not $it") }

private val ints = ListSerializer(Int.serializer())

private object AreaJson : Via<BlockArea, List<Int>>("io.github.noxaur.dragen.Area", ints, { listOf(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ) }, { six(it).let { at -> BlockArea(at[0], at[1], at[2], at[3], at[4], at[5]) } })

@Serializable
private class PartShape(val name: String, val box: List<Double>)

@Serializable
private class EntityShape(val id: Int, val type: String, val x: Double, val y: Double, val z: Double, val yaw: Double, val pitch: Double, val name: String, val parts: List<PartShape>)

private object EntityJson : Via<SeenEntity, EntityShape>(
    "io.github.noxaur.dragen.Entity",
    EntityShape.serializer(),
    { entity ->
        val parts = entity.parts.map { PartShape(it.name, listOf(it.box.min.x, it.box.min.y, it.box.min.z, it.box.max.x, it.box.max.y, it.box.max.z)) }
        EntityShape(entity.id, entity.type, entity.position.x, entity.position.y, entity.position.z, entity.yaw, entity.pitch, entity.name, parts)
    },
    { shape ->
        val parts = shape.parts.map { part -> six(part.box).let { SeenPart(part.name, Box(Vec3(it[0], it[1], it[2]), Vec3(it[3], it[4], it[5]))) } }
        SeenEntity(shape.id, shape.type, Vec3(shape.x, shape.y, shape.z), shape.yaw, shape.pitch, shape.name, parts)
    },
)

@Serializable
private class BarShape(val name: String, val progress: Double)

private object BarJson : Via<SeenBossBar, BarShape>("io.github.noxaur.dragen.Bar", BarShape.serializer(), { BarShape(it.name, it.progress) }, { SeenBossBar(it.name, it.progress) })

private val strict = Json

fun journalLine(time: Long, record: JournalRecord, tick: Int): String {
    val json = strict.encodeToJsonElement(JournalRecord.serializer(), record).jsonObject
    return rawCaptureLine(time, json.getValue("type").jsonPrimitive.content, JsonObject(json - "type"), tick)
}

private val envelope = setOf("t", "tick", "type", "data")

/** @keep Null for a line outside the journal. A line inside it fails unless it is the line's four fields, two of them
 * whole numbers, around data that reads as one of the kinds above, with exactly its fields, so no text reaches a fixture
 * that no redaction rule has looked at. */
fun readJournal(line: JsonObject): JournalRecord? {
    val type = line.getValue("type").jsonPrimitive
    if (!type.content.startsWith("feed.")) return null
    check(line.keys == envelope) { "A ${type.content} line holds ${line.keys}, and a journal line holds only $envelope." }
    fun number(key: String) = (line.getValue(key) as? JsonPrimitive)?.takeUnless { it.isString }
    check(number("t")?.longOrNull != null && number("tick")?.intOrNull != null) {
        "A ${type.content} line's t is ${line["t"]} and its tick ${line["tick"]}, and a journal line's are whole numbers, a long and an int."
    }
    val data = line.getValue("data").jsonObject
    check("type" !in data) { "A ${type.content} line's data holds a type, which only the line itself names." }
    return try {
        strict.decodeFromJsonElement(JournalRecord.serializer(), JsonObject(data + ("type" to JsonPrimitive(type.content))))
    } catch (e: SerializationException) {
        throw IllegalStateException("A ${type.content} line does not read as a kind of JournalRecord with exactly its fields: ${e.message}. A new kind is a class under Observation, with its rule in Redactor.", e)
    } catch (e: IllegalArgumentException) {
        throw IllegalStateException("A ${type.content} line does not read as a kind of JournalRecord: ${e.message}", e)
    }
}

fun interface Journal {
    fun record(time: Long, record: JournalRecord)
}
