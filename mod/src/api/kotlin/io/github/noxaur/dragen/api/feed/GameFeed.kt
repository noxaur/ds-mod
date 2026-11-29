package io.github.noxaur.dragen.api.feed

import io.github.noxaur.dragen.api.Box
import io.github.noxaur.dragen.api.Counts
import io.github.noxaur.dragen.api.Unread
import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.world.BlockArea

public class Watch(public val blocks: Set<String>, public val areas: List<BlockArea>, public val entities: Set<String>) {
    override fun equals(other: Any?): Boolean = other is Watch && blocks == other.blocks && areas == other.areas && entities == other.entities

    override fun hashCode(): Int = 31 * (31 * blocks.hashCode() + areas.hashCode()) + entities.hashCode()

    override fun toString(): String = "Watch(${blocks.size} blocks, ${areas.size} areas, ${entities.size} entities)"

    public companion object {
        public val NOTHING: Watch = Watch(emptySet(), emptyList(), emptySet())
    }
}

public class SeenBossBar(public val name: String, public val progress: Double)

public class SeenPart(public val name: String, public val box: Box)

public class SeenEntity(
    public val id: Int,
    public val type: String,
    public val position: Vec3,
    public val yaw: Double,
    public val pitch: Double,
    public val name: String,
    public val parts: List<SeenPart>,
)

/** @keep A part of the API that reads what the game shows. Each is handed every observation its watch asks for, and is
 * known in a capture's journal by its name, which never changes. */
internal interface Area {
    val name: String

    val wanted: Watch

    fun block(x: Int, y: Int, z: Int, state: String)

    fun chat(text: String)

    fun self(name: String)

    fun tabList(rows: List<String>)

    fun sidebar(lines: List<String>)

    fun bossBars(bars: List<SeenBossBar>)

    fun entities(seen: List<SeenEntity>)

    fun tick()

    fun forget(area: BlockArea)

    fun worldChanged()
}

/** @keep The write side of the API: the world's edge hands it what the game shows, once, and a reader is never handed it.
 * The feed wants what any area wants, read from each area every time, since an area that stops watching forgets what it
 * saw as it is asked, and the same watch comes back until one changes. Each area is handed only the entities and blocks
 * its own watch asked for, and one that throws is counted and doesn't stop the others. With one area, what the edge
 * filtered is already that area's, so it is handed on as it came. */
public class GameFeed internal constructor(private val areas: List<Area>, private val counts: Counts) {
    private val seen = arrayOfNulls<Watch>(areas.size)
    private var union = Watch.NOTHING

    /** @keep What each area wants, by its name, a new map only when one of them changes. */
    public var wantedBy: Map<String, Watch> = emptyMap()
        private set

    public val wanted: Watch
        get() {
            var changed = false
            for (i in areas.indices) {
                val watch = areas[i].wanted
                if (watch !== seen[i]) {
                    seen[i] = watch
                    changed = true
                }
            }
            if (changed) {
                union = union()
                wantedBy = areas.indices.associate { areas[it].name to (seen[it] ?: Watch.NOTHING) }
            }
            return union
        }

    private fun union(): Watch {
        val wanting = seen.filter { it != null && it !== Watch.NOTHING }.filterNotNull()
        return when (wanting.size) {
            0 -> Watch.NOTHING
            1 -> wanting[0]
            else -> Watch(wanting.flatMapTo(HashSet()) { it.blocks }, wanting.flatMap { it.areas }, wanting.flatMapTo(HashSet()) { it.entities })
        }
    }

    private inline fun at(area: Int, call: (Area) -> Unit) {
        try {
            call(areas[area])
        } catch (e: Exception) {
            counts.count(Unread.AreaFailed)
        }
    }

    private inline fun each(call: (Area) -> Unit) {
        for (i in areas.indices) at(i, call)
    }

    private fun watchOf(area: Int) = seen[area] ?: Watch.NOTHING

    public fun block(x: Int, y: Int, z: Int, state: String) {
        if (areas.size == 1) return each { it.block(x, y, z, state) }
        val id = state.substringBefore('[')
        for (i in areas.indices) {
            val watch = watchOf(i)
            if (id in watch.blocks || watch.areas.any { it.containsBlock(x, y, z) }) at(i) { it.block(x, y, z, state) }
        }
    }

    public fun chat(text: String): Unit = each { it.chat(text) }

    /** @keep The player's own name, which the server's chat writes as "You". */
    public fun self(name: String): Unit = each { it.self(name) }

    public fun tabList(rows: List<String>): Unit = each { it.tabList(rows) }

    public fun sidebar(lines: List<String>): Unit = each { it.sidebar(lines) }

    public fun bossBars(bars: List<SeenBossBar>): Unit = each { it.bossBars(bars) }

    public fun entities(seen: List<SeenEntity>) {
        if (areas.size == 1) return each { it.entities(seen) }
        for (i in areas.indices) {
            val wanted = watchOf(i).entities
            at(i) { it.entities(seen.filter { entity -> entity.type in wanted }) }
        }
    }

    public fun tick(): Unit = each { it.tick() }

    public fun forget(area: BlockArea): Unit = each { it.forget(area) }

    public fun worldChanged(): Unit = each { it.worldChanged() }
}
