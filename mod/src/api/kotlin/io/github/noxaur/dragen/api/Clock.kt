package io.github.noxaur.dragen.api

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** @keep The clock reads the wall time itself, so a reader can't pass one that disagrees, and a test hands it its own. Only the feed built beside it can move it. */
public class GameClock internal constructor(private val wall: () -> Long) {
    private val arrived = ArrayDeque<Long>()
    private val ticks = ArrayDeque<Long>()

    public var tick: Tick = Tick(0.0)
        private set

    /** @keep The server's ticks per second over the last ten seconds of its time packets, unknown until they span 1.5
     * seconds. With no packet for three seconds the span runs to now, so a stalled server falls. */
    public val tps: Double?
        get() {
            if (arrived.isEmpty()) return null
            val newest = arrived.last()
            val at = wall()
            val end = if (at - newest > STALL_MILLIS) at else newest
            val span = end - arrived.first()
            if (span < MIN_SPAN_MILLIS) return null
            return ((ticks.last() - ticks.first()) * 1000.0 / span).coerceIn(0.0, TICKS_PER_SECOND)
        }

    internal fun wallMillis(): Long = wall()

    public fun realTime(span: TickSpan): Duration = (span.ticks * 1000.0 / rate()).milliseconds

    public fun realTimeUntil(tick: Tick): Duration = realTime(tick - this.tick)

    internal fun time(gameTime: Long) {
        val at = wall()
        if (ticks.isNotEmpty() && gameTime < ticks.last()) clear()
        arrived.addLast(at)
        ticks.addLast(gameTime)
        while (arrived.size > 2 && at - arrived[0] > TPS_WINDOW_MILLIS) {
            arrived.removeFirst()
            ticks.removeFirst()
        }
    }

    internal fun advance(gameTime: Long) {
        tick = Tick(gameTime.toDouble())
    }

    internal fun clear() {
        arrived.clear()
        ticks.clear()
    }

    /** @keep A rate read from one pair of time packets jitters with the network, so one at or above HEALTHY_RATE is the
     * server's full rate. */
    private fun rate(): Double {
        val last = ticks.size - 1
        if (last < 1) return TICKS_PER_SECOND
        val span = arrived[last] - arrived[last - 1]
        if (span <= 0) return TICKS_PER_SECOND
        val rate = (ticks[last] - ticks[last - 1]) * 1000.0 / span
        return (if (rate >= HEALTHY_RATE) TICKS_PER_SECOND else rate.coerceAtLeast(0.0)).coerceAtLeast(MIN_RATE)
    }

    private companion object {
        const val TICKS_PER_SECOND = 20.0
        const val TPS_WINDOW_MILLIS = 10_000L
        const val MIN_SPAN_MILLIS = 1_500L
        const val STALL_MILLIS = 3_000L
        const val HEALTHY_RATE = 19.5

        /** @keep A frozen server measures 0, which would stall every conversion to real time. */
        const val MIN_RATE = 1.0
    }
}

/** @keep A separate object from the clock, so a reader can't cast the clock to its feed. */
public class ClockFeed internal constructor(private val clock: GameClock) {
    public fun time(gameTime: Long): Unit = clock.time(gameTime)

    public fun tick(gameTime: Long): Unit = clock.advance(gameTime)

    public fun clear(): Unit = clock.clear()
}
