package io.github.noxaur.dragen.api

import kotlin.math.sqrt

public class Vec3(public val x: Double, public val y: Double, public val z: Double) {
    public operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)

    public operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

    public operator fun times(scale: Double): Vec3 = Vec3(x * scale, y * scale, z * scale)

    public val length: Double get() = sqrt(x * x + y * y + z * z)

    override fun equals(other: Any?): Boolean = other is Vec3 && x == other.x && y == other.y && z == other.z

    override fun hashCode(): Int = 31 * (31 * x.hashCode() + y.hashCode()) + z.hashCode()

    override fun toString(): String = "($x, $y, $z)"

    public companion object {
        public val ZERO: Vec3 = Vec3(0.0, 0.0, 0.0)
    }
}

public class Box(public val min: Vec3, public val max: Vec3) {
    public operator fun contains(position: Vec3): Boolean =
        position.x in min.x..max.x && position.y in min.y..max.y && position.z in min.z..max.z

    override fun equals(other: Any?): Boolean = other is Box && min == other.min && max == other.max

    override fun hashCode(): Int = 31 * min.hashCode() + max.hashCode()

    override fun toString(): String = "Box($min, $max)"
}
