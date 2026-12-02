package io.github.noxaur.dragen.api

import io.github.noxaur.dragen.api.boss.dragon.DragonBoss
import io.github.noxaur.dragen.api.boss.dragon.DragonFeed
import io.github.noxaur.dragen.api.boss.dragon.SeenBossBar
import io.github.noxaur.dragen.api.boss.dragon.SeenEntity
import io.github.noxaur.dragen.api.boss.dragon.SeenPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.io.path.useLines

/** @keep A rig can feed the system of a `Game`, so a feature's listeners are tested through the mod's own wiring. */
class DragonRig(system: GameSystem? = null) {
    private var wall = 0L
    val system: GameSystem = system ?: GameSystem { wall }
    val api: DragonBoss get() = system.api.boss.dragon
    val feed: DragonFeed get() = system.dragon

    fun tick(gameTime: Long) {
        system.clock.tick(gameTime)
        feed.tick()
    }

    fun time(gameTime: Long, at: Long) {
        wall = at
        system.clock.time(gameTime)
    }

    fun replay(onTick: (tick: Long) -> Unit = {}) = DragonReplay(this, onTick)
}

class DragonReplay(private val rig: DragonRig, private val onTick: (tick: Long) -> Unit = {}) {
    private val feed = rig.feed

    private val moving = LinkedHashMap<Int, JsonObject>()
    private val names = HashMap<Int, String>()
    private var tick = -1L

    fun play(capture: Path) = capture.useLines { lines -> lines.filter(String::isNotBlank).forEach(::line) }.also { end() }

    private fun end() {
        if (tick < 0) return
        rig.system.clock.tick(tick)
        val watched = feed.wanted.entities
        feed.entities(moving.mapNotNull { (id, it) -> entity(id, it).takeIf { seen -> seen.type in watched } })
        feed.tick()
        onTick(tick)
    }

    private fun quiet(until: Long) {
        while (tick in 0 until until - 1) {
            tick++
            end()
        }
    }

    private fun entity(id: Int, json: JsonObject) = SeenEntity(
        id,
        json.getValue("entity").jsonPrimitive.content,
        Vec3(json.d("x"), json.d("y"), json.d("z")),
        json.d("yaw"),
        json.d("pitch"),
        names[id].orEmpty(),
        json["parts"]?.jsonArray?.map {
            val part = it.jsonObject
            val reach = part.d("w") / 2
            SeenPart(part.getValue("name").jsonPrimitive.content, Box(Vec3(part.d("x") - reach, part.d("y"), part.d("z") - reach), Vec3(part.d("x") + reach, part.d("y") + part.d("h"), part.d("z") + reach)))
        }.orEmpty(),
    )

    private fun JsonObject.d(key: String) = getValue(key).jsonPrimitive.double

    private fun line(line: String) {
        val json = Json.parseToJsonElement(line).jsonObject
        val at = json["tick"]?.jsonPrimitive?.int?.toLong() ?: maxOf(tick, 0)
        if (at != tick) {
            end()
            quiet(at)
            tick = at
        }
        val data = json.getValue("data").jsonObject
        when (json.getValue("type").jsonPrimitive.content) {
            "world" -> {
                moving.clear()
                feed.worldChanged()
            }
            "time" -> rig.time(data.getValue("gameTime").jsonPrimitive.content.toLong(), json.getValue("t").jsonPrimitive.content.toLong())
            "system" -> feed.chat(data.getValue("text").jsonObject.getValue("plain").jsonPrimitive.content)
            "sidebar" -> feed.sidebar(data["lines"]?.jsonArray?.map { it.jsonObject.getValue("plain").jsonPrimitive.content }.orEmpty())
            "tablist" -> feed.tabList(data.getValue("rows").jsonArray.map { it.jsonObject.getValue("plain").jsonPrimitive.content })
            "bossbars" -> feed.bossBars(data.getValue("bars").jsonArray.map { SeenBossBar(it.jsonObject.getValue("text").jsonPrimitive.content, it.jsonObject.d("progress")) })
            "block" -> feed.block(data.getValue("x").jsonPrimitive.int, data.getValue("y").jsonPrimitive.int, data.getValue("z").jsonPrimitive.int, data.getValue("state").jsonPrimitive.content)
            "seen", "renamed" -> names[data.getValue("id").jsonPrimitive.int] = data.getValue("name").jsonObject.getValue("plain").jsonPrimitive.content
            "motion" -> for ((id, entry) in data) if (entry is JsonNull) moving.remove(id.toInt()) else moving[id.toInt()] = entry.jsonObject
        }
    }
}
