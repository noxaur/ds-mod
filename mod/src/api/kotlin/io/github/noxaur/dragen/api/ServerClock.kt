package io.github.noxaur.dragen.api

public interface ServerClock : Clock {
    public val updates: Int

    public fun millis(now: Long): Long

    public fun wall(span: Long): Long

    public fun tps(now: Long): Double?
}

/** @keep Only the code that built the TimeSystem holds the feed, so no reader can move the clock. */
public interface ClockFeed {
    public fun time(gameTime: Long, now: Long)

    public fun tick(gameTime: Long)

    public fun clear(now: Long)
}

public class TimeSystem {
    private val measured = MeasuredClock()

    public val clock: ServerClock get() = measured

    public val feed: ClockFeed get() = measured.feed
}

internal class MeasuredClock : ServerClock {
    private val arrived = ArrayDeque<Long>()
    private val ticks = ArrayDeque<Long>()
    private var offset = 0L
    private var shift = 0L

    override var now: Tick = Tick(0.0)
        private set

    override var updates: Int = 0
        private set

    override val rate: TickRate get() = TickRate(measured().coerceAtLeast(MIN_RATE))

    /** @keep A separate object, so a reader can't cast the clock to its feed. */
    val feed: ClockFeed = object : ClockFeed {
        override fun time(gameTime: Long, now: Long) {
            if (ticks.isNotEmpty() && gameTime < ticks.last()) clear(now)
            if (ticks.isEmpty()) offset = now + shift - gameTime * TICK_MILLIS
            arrived.addLast(now)
            ticks.addLast(gameTime)
            while (arrived.size > 2 && now - arrived[1] >= TPS_WINDOW_MILLIS) {
                arrived.removeFirst()
                ticks.removeFirst()
            }
            updates++
        }

        override fun tick(gameTime: Long) {
            this@MeasuredClock.now = Tick(gameTime.toDouble())
        }

        override fun clear(now: Long) {
            shift = millis(now) - now
            arrived.clear()
            ticks.clear()
            updates++
        }
    }

    override fun millis(now: Long): Long {
        if (ticks.isEmpty()) return now + shift
        val since = (now - arrived.last()).coerceIn(0, STALL_MILLIS)
        return offset + ticks.last() * TICK_MILLIS + (since * measured() / TICKS_PER_SECOND).toLong()
    }

    override fun wall(span: Long): Long = (span * TICKS_PER_SECOND / rate.perSecond).toLong()

    /** @keep A rate read from one pair of time packets jitters with the network, so one at or above HEALTHY_RATE is the
     * server's full rate. */
    private fun measured(): Double {
        val last = ticks.size - 1
        if (last < 1) return TICKS_PER_SECOND
        val span = arrived[last] - arrived[last - 1]
        if (span <= 0) return TICKS_PER_SECOND
        val rate = (ticks[last] - ticks[last - 1]) * 1000.0 / span
        return if (rate >= HEALTHY_RATE) TICKS_PER_SECOND else rate.coerceAtLeast(0.0)
    }

    override fun tps(now: Long): Double? {
        if (arrived.isEmpty()) return null
        val newest = arrived.last()
        val end = if (now - newest > STALL_MILLIS) now else newest
        val span = end - arrived.first()
        if (span < MIN_SPAN_MILLIS) return null
        return ((ticks.last() - ticks.first()) * 1000.0 / span).coerceIn(0.0, TICKS_PER_SECOND)
    }

    private companion object {
        const val TICK_MILLIS = 50L
        const val TICKS_PER_SECOND = 20.0
        const val TPS_WINDOW_MILLIS = 10_000L
        const val MIN_SPAN_MILLIS = 1_500L
        const val STALL_MILLIS = 3_000L
        const val HEALTHY_RATE = 19.5

        /** @keep A frozen server measures 0, which would stall every conversion to real time. */
        const val MIN_RATE = 1.0
    }
}
