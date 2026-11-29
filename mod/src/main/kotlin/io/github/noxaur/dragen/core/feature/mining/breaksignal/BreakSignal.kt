package io.github.noxaur.dragen.core.feature.mining.breaksignal

import io.github.noxaur.dragen.core.config.DragenConfig
import io.github.noxaur.dragen.core.config.Store
import io.github.noxaur.dragen.core.feature.Feature
import io.github.noxaur.dragen.core.feature.HasFeature
import io.github.noxaur.dragen.core.feature.ServerClock
import io.github.noxaur.dragen.core.game.Area
import io.github.noxaur.dragen.core.game.BlockBroken
import io.github.noxaur.dragen.core.game.BlockCracked
import io.github.noxaur.dragen.core.game.Breaker
import io.github.noxaur.dragen.core.game.PingMeasured
import io.github.noxaur.dragen.core.game.blockKey
import io.github.noxaur.dragen.core.heart.Breaks
import io.github.noxaur.dragen.core.text.Role
import kotlin.math.roundToInt

/** @keep The server starts a dig when the player's start reaches it and breaks the block N ticks later, and a move to the
 * next block reaches it after the same trip, so ping cancels. The client sends a fresh start for the same block whenever
 * its held item changes, and dragsim.co rewrites the drill on every break, so the clock restarts at the last start the
 * client sent. In a capture with send times, a move 3 or more client ticks after the last start of a 4-tick dig lost 0
 * blocks in 23, and one 1 or 2 ticks after lost 15 in 20. */
class BreakSignal(config: DragenConfig) : HasFeature {
    override val feature = Feature(
        config, "break-signal", Area.ANYWHERE, Store.GENERAL,
        "Tint the block you mine, and change it once the server breaks it.",
        default = false,
    )

    val digging = feature.color("breakSignalDigging", "Digging", "Pick the box's color while the server still digs.", Role.WARNING.argb())
    val broken = feature.color("breakSignalBroken", "Broken", "Pick the box's color once the server has broken the block.", Role.GOOD.argb())
    val sound = feature.switch("breakSignalSound", "Sound", "Also play a sound when the server breaks the block.", default = false)

    private val clock = ServerClock(feature)

    private class Dig(val block: String, val at: Long) {
        val stages = ArrayList<Int>()
    }

    /** @keep A player who moves on before the break sees it on the next block, so two digs can be open at once. */
    private val digs by feature.world { HashMap<Long, Dig>() }
    private val learned by feature.session { HashMap<String, Int>() }

    var ping: Long? by feature.session { null }
        private set

    /** @keep A start that lags on its way up lets the move after it catch up and end the dig. On a server at 290 ms, the 5
     * moves 3 ticks after a start that the server lost had their first crack back in 331 ms or more, and the kept ones in
     * 304 or less, while the pings barely varied. So the room comes from the digs' own round trips, the 90th percentile
     * over the median in ticks, which was 0 on a server at 120 ms and 1 at 290 ms. Until 10 digs have answered, it keeps a tick. */
    private val lags by feature.session { ArrayDeque<Int>() }

    init {
        feature.on<BlockCracked> { crack, now -> cracked(crack, now) }
        feature.on<BlockBroken> { block, now -> if (block.by == Breaker.PLAYER) broke(block, now) }
        feature.on<PingMeasured> { measured, _ -> ping = measured.millis }
    }

    private fun cracked(crack: BlockCracked, now: Long) {
        val key = blockKey(crack.x, crack.y, crack.z)
        val dig = digs[key]
        if (crack.stage == 0 || dig == null) {
            digs.values.removeIf { now - it.at > FORGET_MILLIS }
            digs[key] = Dig(crack.block, now).also { it.stages += crack.stage }
        } else if (crack.stage > dig.stages.last()) {
            dig.stages += crack.stage
        }
    }

    private fun broke(block: BlockBroken, now: Long) {
        val dig = digs.remove(blockKey(block.x, block.y, block.z)) ?: return
        if (dig.stages.first() != 0) return
        learned[dig.block] = ticks(dig.stages) ?: ((now - dig.at).toDouble() / clock.wall(TICK_MILLIS) + 1).roundToInt()
    }

    /** @keep A dig of up to 10 ticks shows each tick's stage once, as `10 * tick / ticks` rounded down, so the stages name the
     * count. In a capture the last stage came in the same client tick as the break and was never seen, so 0, 2 and 5 were a
     * 4-tick dig. A longer dig repeats stages, and a stage missed in the middle breaks the pattern, so both are timed. */
    private fun ticks(stages: List<Int>): Int? = if (stages.size >= STAGES) null else listOf(stages.size + 1, stages.size).firstOrNull { count ->
        count <= STAGES && stages.indices.all { stages[it] == STAGES * it / count }
    }

    /** @keep A block dug before in this session takes the ticks its last full dig took, which covers the tool, perks and
     * abilities the server applied. Otherwise the wiki's formula needs the player's Mining Speed. */
    fun ticksToSafe(block: String): Int? {
        val ticks = learned[block] ?: formula(block) ?: return null
        return (ticks - 2).coerceAtLeast(0) + room()
    }

    fun answered(ticks: Int) {
        lags.addLast(ticks)
        if (lags.size > LAGS) lags.removeFirst()
    }

    private fun room(): Int {
        if (lags.size < MIN_LAGS) return 1
        val sorted = lags.sorted()
        return sorted[sorted.size * 9 / 10] - sorted[sorted.size / 2]
    }

    private fun formula(block: String): Int? {
        val strength = Breaks.strength(block) ?: return null
        val speed = feature.player.stats[SPEED]?.value ?: return null
        return Breaks.serverTicks(strength, speed)
    }

    private companion object {
        const val SPEED = "Mining Speed"
        const val TICK_MILLIS = 50L
        const val STAGES = 10
        const val FORGET_MILLIS = 15_000L
        const val LAGS = 40
        const val MIN_LAGS = 10
    }
}
