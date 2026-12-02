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

/** @keep An area's name is written into committed journal fixtures, so it never changes, and its watch stays the same instance until it changes. An area overrides only what it reads. */
internal interface Area {
    val name: String

    val wanted: Watch

    /** @keep An area that never watches the world, such as the activity, is handed no blocks or entities, so the one that does keeps them unfiltered. */
    val scans: Boolean get() = true

    /** @keep Whether the area wants the names of slayer bosses that come into view, which costs a scan of every named mob each tick. */
    val slayerBosses: Boolean get() = false

    fun block(x: Int, y: Int, z: Int, state: String) = Unit

    fun chat(text: String) = Unit

    fun self(name: String) = Unit

    fun tabList(rows: List<String>) = Unit

    fun sidebar(lines: List<String>) = Unit

    /** @keep The title of the container the player just opened, or null for their own inventory, which is how a menu closes. */
    fun container(title: String?) = Unit

    /** @keep The type of an entity the player just hit, such as `minecraft:ender_dragon` for any part of the dragon. */
    fun hit(entity: String) = Unit

    /** @keep The name of a mob the player just killed, as the server names it over its head. */
    fun kill(name: String) = Unit

    /** @keep The name over a slayer boss that just came into view, any player's, as `☠ Revenant Horror I 1.5M/3.8M❤`. */
    fun slayerBoss(name: String) = Unit

    fun bossBars(bars: List<SeenBossBar>) = Unit

    fun entities(seen: List<SeenEntity>) = Unit

    fun tick() = Unit

    fun forget(area: BlockArea) = Unit

    fun worldChanged() = Unit
}

public class GameFeed internal constructor(private val areas: List<Area>, private val counts: Counts) {
    private val seen = arrayOfNulls<Watch>(areas.size)
    private val scanning = areas.indices.filter { areas[it].scans }.toIntArray()
    private var union = Watch.NOTHING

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
        if (scanning.size == 1) return at(scanning[0]) { it.block(x, y, z, state) }
        val id = state.substringBefore('[')
        for (i in scanning) {
            val watch = watchOf(i)
            if (id in watch.blocks || watch.areas.any { it.containsBlock(x, y, z) }) at(i) { it.block(x, y, z, state) }
        }
    }

    public fun chat(text: String): Unit = each { it.chat(text) }

    /** @keep The player's own name, which the server's chat writes as "You". */
    public fun self(name: String): Unit = each { it.self(name) }

    public fun tabList(rows: List<String>): Unit = each { it.tabList(rows) }

    public fun sidebar(lines: List<String>): Unit = each { it.sidebar(lines) }

    public fun container(title: String?): Unit = each { it.container(title) }

    public fun hit(entity: String): Unit = each { it.hit(entity) }

    public fun kill(name: String): Unit = each { it.kill(name) }

    public val wantsSlayerBosses: Boolean
        get() {
            for (area in areas) if (area.slayerBosses) return true
            return false
        }

    public fun slayerBoss(name: String): Unit = each { it.slayerBoss(name) }

    public fun bossBars(bars: List<SeenBossBar>): Unit = each { it.bossBars(bars) }

    public fun entities(seen: List<SeenEntity>) {
        if (scanning.size == 1) return at(scanning[0]) { it.entities(seen) }
        for (i in scanning) {
            val wanted = watchOf(i).entities
            at(i) { it.entities(seen.filter { entity -> entity.type in wanted }) }
        }
    }

    public fun tick(): Unit = each { it.tick() }

    public fun forget(area: BlockArea): Unit = each { it.forget(area) }

    public fun worldChanged(): Unit = each { it.worldChanged() }
}
