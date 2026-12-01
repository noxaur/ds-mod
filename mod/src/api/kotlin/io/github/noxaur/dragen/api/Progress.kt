package io.github.noxaur.dragen.api

@JvmInline
public value class Progress internal constructor(public val fraction: Double)

internal fun <T> List<T>.frozen(): List<T> = java.util.Collections.unmodifiableList(this)
