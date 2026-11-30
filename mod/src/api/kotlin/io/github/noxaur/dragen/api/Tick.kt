package io.github.noxaur.dragen.api

import kotlin.math.floor

/** @keep A number of game ticks. It becomes real time only through the clock, which knows the rate the server runs at. */
@JvmInline
public value class TickSpan(public val ticks: Double) : Comparable<TickSpan> {
    public operator fun plus(other: TickSpan): TickSpan = TickSpan(ticks + other.ticks)

    public operator fun minus(other: TickSpan): TickSpan = TickSpan(ticks - other.ticks)

    override fun compareTo(other: TickSpan): Int = ticks.compareTo(other.ticks)

    public companion object {
        public val Zero: TickSpan = TickSpan(0.0)
    }
}

internal val Int.ticks: TickSpan get() = TickSpan(toDouble())

/** @keep A point on the client world's game time. The client adds one to it each tick while its world runs normally, so it
 * stops while the server freezes ticking, and the server overwrites it with each time packet, so it can step either way
 * then. It starts again in each world, so two ticks from different worlds don't compare. The fraction is the part of a
 * tick a frame has drawn past the last whole one. */
@JvmInline
public value class Tick(public val value: Double) : Comparable<Tick> {
    public val whole: Long get() = floor(value).toLong()

    public val fraction: Double get() = value - whole

    public operator fun plus(span: TickSpan): Tick = Tick(value + span.ticks)

    public operator fun minus(span: TickSpan): Tick = Tick(value - span.ticks)

    public operator fun minus(earlier: Tick): TickSpan = TickSpan(value - earlier.value)

    override fun compareTo(other: Tick): Int = value.compareTo(other.value)

    public companion object {
        public fun of(gameTime: Long): Tick = Tick(gameTime.toDouble())

        public fun of(gameTime: Long, partial: Double): Tick {
            require(partial in 0.0..<1.0) { "A partial tick is in [0, 1), not $partial" }
            return Tick(gameTime + partial)
        }
    }
}
