package io.github.noxaur.dragen.core.feature.mining.breaksignal

import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.feature.ServerClock
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.heart.Breaks
import io.github.noxaur.dragen.core.text.Role

/** @keep The server counts a dig from when the player's start reaches it, and a move to the next block reaches it after
 * the same trip, so the one-way trip cancels and ping takes no part. The offset's default tick covers a move that
 * reaches the server on the break's own tick, which ends the dig before the break. */
class BreakSignal(config: DragenConfig) : HasFeature {
    override val feature = Feature(
        config, "break-signal", Area.ANYWHERE, Store.GENERAL,
        "Tint the block you mine, and change it once the server breaks it.",
        default = false,
    )

    val digging = feature.color("breakSignalDigging", "Digging", "Pick the box's color while the server still digs.", Role.WARNING.argb())
    val broken = feature.color("breakSignalBroken", "Broken", "Pick the box's color once the server has broken the block.", Role.GOOD.argb())
    val sound = feature.switch("breakSignalSound", "Sound", "Also play a sound when the server breaks the block.", default = false)
    val offset = feature.number("breakSignalOffset", "Offset", "Move the change later, or earlier if negative.", 50f, -200f..300f, step = 10f, unit = " ms")

    private val clock = ServerClock(feature)

    fun brokenAt(block: String, started: Long): Long? {
        val strength = Breaks.strength(block) ?: return null
        val speed = feature.player.stats[SPEED]?.value ?: return null
        return started + clock.wall(Breaks.serverTicks(strength, speed) * TICK_MILLIS) + offset.value.toLong()
    }

    private companion object {
        const val SPEED = "Mining Speed"
        const val TICK_MILLIS = 50L
    }
}
