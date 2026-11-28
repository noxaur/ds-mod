package io.github.noxaur.dragen.core.feature

import io.github.noxaur.dragen.core.game.LeftServer
import io.github.noxaur.dragen.core.game.ServerTime
import io.github.noxaur.dragen.core.game.WorldChanged

/** @keep A cooldown is read in real milliseconds and runs on the server's ticks, so this clock counts the server's time in
 * milliseconds, stepping with its time packets and running between them at the rate the API's clock measures. */
class ServerClock(private val feature: Feature) {
    private var arrived: Long? = null
    private var tick = 0L
    private var offset = 0L
    private var shift = 0L

    var updates = 0
        private set

    private val rate get() = feature.api.clock.rate.perSecond

    init {
        feature.on<ServerTime> { time, now -> record(now, time.gameTime) }
        feature.on<WorldChanged> { _, now -> clear(now) }
        feature.on<LeftServer> { _, now -> clear(now) }
    }

    private fun record(now: Long, gameTime: Long) {
        if (arrived != null && gameTime < tick) clear(now)
        if (arrived == null) offset = now + shift - gameTime * TICK_MILLIS
        arrived = now
        tick = gameTime
        updates++
    }

    private fun clear(now: Long) {
        shift = millis(now) - now
        arrived = null
        updates++
    }

    fun millis(now: Long): Long {
        val at = arrived ?: return now + shift
        val since = (now - at).coerceIn(0, STALL_MILLIS)
        return offset + tick * TICK_MILLIS + (since * rate / TICKS_PER_SECOND).toLong()
    }

    fun wall(span: Long): Long = (span * TICKS_PER_SECOND / rate).toLong()

    private companion object {
        const val TICK_MILLIS = 50L
        const val TICKS_PER_SECOND = 20.0
        const val STALL_MILLIS = 3_000L
    }
}
