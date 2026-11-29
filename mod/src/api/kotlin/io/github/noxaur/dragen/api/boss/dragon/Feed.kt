package io.github.noxaur.dragen.api.boss.dragon

import io.github.noxaur.dragen.api.Box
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

/** @keep The write side of the dragon API: the world's edge calls it, and a reader is never handed it. */
public abstract class DragonFeed internal constructor() {
    public abstract val wanted: Watch

    public abstract fun block(x: Int, y: Int, z: Int, state: String)

    public abstract fun chat(text: String)

    /** @keep The player's own name, which the server's chat writes as "You". */
    public abstract fun self(name: String)

    public abstract fun tabList(rows: List<String>)

    public abstract fun sidebar(lines: List<String>)

    public abstract fun bossBars(bars: List<SeenBossBar>)

    public abstract fun entities(seen: List<SeenEntity>)

    public abstract fun tick()

    public abstract fun forget(area: BlockArea)

    public abstract fun worldChanged()
}
