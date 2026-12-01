package io.github.noxaur.dragen.api

@JvmInline
public value class Progress internal constructor(public val fraction: Double)

/** @keep A list the API hands out is shared by every reader of the tick, so none can change it for the others. */
internal fun <T> List<T>.frozen(): List<T> = java.util.Collections.unmodifiableList(this)
