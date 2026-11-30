package io.github.noxaur.dragen.api

/** @keep A fact the game may not show is known or unknown, and a reader must handle unknown before it can reach the value. This sealed class is the only one in the API and stays at these two cases. */
public sealed class Known<out T : Any> {
    public class Value<out T : Any> internal constructor(public val value: T) : Known<T>() {
        override fun equals(other: Any?): Boolean = other is Value<*> && value == other.value

        override fun hashCode(): Int = value.hashCode()

        override fun toString(): String = "Known($value)"
    }

    public data object Unknown : Known<Nothing>()

    public fun orNull(): T? = (this as? Value)?.value
}

@JvmInline
public value class Progress internal constructor(public val fraction: Double)

/** @keep A list the API hands out is shared by every reader of the tick, so none can change it for the others. */
internal fun <T> List<T>.frozen(): List<T> = java.util.Collections.unmodifiableList(this)
