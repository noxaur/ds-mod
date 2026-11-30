package io.github.noxaur.dragen.api

/** @keep The game writes "You" in place of the player's own name, so the API puts the name back and says whether it is the player. */
public class Player internal constructor(public val name: String, public val self: Boolean) {
    override fun equals(other: Any?): Boolean = other is Player && name == other.name && self == other.self

    override fun hashCode(): Int = 31 * name.hashCode() + self.hashCode()

    override fun toString(): String = if (self) "$name (you)" else name
}
