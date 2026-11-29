package io.github.noxaur.dragen.api.world

import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.api.frozen
import kotlin.math.hypot

public class BlockArea(
    public val minX: Int,
    public val minY: Int,
    public val minZ: Int,
    public val maxX: Int,
    public val maxY: Int,
    public val maxZ: Int,
) {
    public fun containsBlock(x: Int, y: Int, z: Int): Boolean = x in minX..maxX && y in minY..maxY && z in minZ..maxZ

    public operator fun contains(position: Vec3): Boolean =
        position.x >= minX && position.x < maxX + 1 && position.y >= minY && position.y < maxY + 1 && position.z >= minZ && position.z < maxZ + 1

    internal fun across(at: Vec3): Double = hypot(gap(at.x, minX, maxX), gap(at.z, minZ, maxZ))

    private fun gap(at: Double, min: Int, max: Int) = maxOf(min - at, at - (max + 1), 0.0)

    override fun equals(other: Any?): Boolean =
        other is BlockArea && minX == other.minX && minY == other.minY && minZ == other.minZ && maxX == other.maxX && maxY == other.maxY && maxZ == other.maxZ

    override fun hashCode(): Int = listOf(minX, minY, minZ, maxX, maxY, maxZ).hashCode()

    override fun toString(): String = "BlockArea($minX, $minY, $minZ to $maxX, $maxY, $maxZ)"
}

@JvmInline
public value class ZoneName internal constructor(public val name: String) {
    public companion object {
        public val DragonAltar: ZoneName = ZoneName("Dragon Altar")
        public val DraconicAltar: ZoneName = ZoneName("Draconic Altar")
        public val DragonsDenGate: ZoneName = ZoneName("Dragon's Den Gate")
        public val DragonsDenSpawn: ZoneName = ZoneName("Dragon's Den Spawn")
        public val BruiserHideout: ZoneName = ZoneName("Bruiser Hideout")
        public val TheForge: ZoneName = ZoneName("The Forge")
    }
}

public class Zone internal constructor(public val name: ZoneName, public val area: BlockArea) {
    public operator fun contains(position: Vec3): Boolean = position in area

    override fun toString(): String = "Zone(${name.name})"
}

public class World internal constructor() {
    public val zones: List<Zone> get() = Zones.all

    public fun zone(name: ZoneName): Zone? = Zones.all.firstOrNull { it.name == name }

    public fun zoneAt(position: Vec3): Zone? = Zones.all.firstOrNull { position in it.area }
}

/** @keep The server lists no name for these places, so they were picked in the game with the Zone Picker. */
internal object Zones {
    val DRAGON_ALTAR = Zone(ZoneName.DragonAltar, BlockArea(-683, 3, -289, -659, 21, -263))
    val DRACONIC_ALTAR = Zone(ZoneName.DraconicAltar, BlockArea(-605, 4, -284, -584, 15, -267))
    val DRAGONS_DEN_GATE = Zone(ZoneName.DragonsDenGate, BlockArea(-609, 21, -297, -597, 42, -257))
    val DRAGONS_DEN_SPAWN = Zone(ZoneName.DragonsDenSpawn, BlockArea(-631, 14, -279, -624, 18, -273))
    val BRUISER_HIDEOUT = Zone(ZoneName.BruiserHideout, BlockArea(-735, -19, -328, -647, 3, -218))
    val THE_FORGE = Zone(ZoneName.TheForge, BlockArea(-700, 10, -305, -691, 16, -299))

    val all: List<Zone> = listOf(DRAGON_ALTAR, DRACONIC_ALTAR, DRAGONS_DEN_GATE, DRAGONS_DEN_SPAWN, BRUISER_HIDEOUT, THE_FORGE).frozen()
}
