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
import io.github.noxaur.dragen.core.game.blockKey
import io.github.noxaur.dragen.core.heart.Breaks
import io.github.noxaur.dragen.core.text.Role
import io.github.noxaur.dragen.core.world.FILL_ALPHA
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

    val digging = feature.color("breakSignalDigging", "Digging", "Pick the box's color while the server still digs.", Role.WARNING.argb(FILL_ALPHA))
    val broken = feature.color("breakSignalBroken", "Broken", "Pick the box's color once the server has broken the block.", Role.GOOD.argb(FILL_ALPHA))
    val reaction = feature.switch("breakSignalReaction", "Reaction Time", "Turn the tint early by the time you take to react to it.", default = false)
    val sound = feature.switch("breakSignalSound", "Sound", "Also play a sound when the server breaks the block.", default = false)

    private val clock = ServerClock(feature)

    private class Dig(val block: String, val at: Long) {
        val stages = ArrayList<Int>()
    }

    /** @keep A player who moves on before the break sees it on the next block, so two digs can be open at once. */
    private val digs by feature.world { HashMap<Long, Dig>() }
    private val learned by feature.session { HashMap<String, Int>() }

    /** @keep A start that lags on its way up lets the move after it catch up and end the dig. In five captures, a move 3 ticks
     * after the start of a 4-tick dig kept every block whose first crack came back up to 34 ms later than the median, and
     * lost the ones 42 ms or more later, while the pings barely varied. So the room is the digs' own round trips, the 90th
     * percentile over the median past 40 ms, in ticks: at most 34 ms on servers at 120 to 160 ms, and 54 at 290 ms.
     * Whole ticks would read a 3.5-tick trip as a tick of spread. Until 10 digs have answered, it keeps a tick. */
    private val lags by feature.session { ArrayDeque<Long>() }

    init {
        feature.on<BlockCracked> { crack, now -> cracked(crack, now) }
        feature.on<BlockBroken> { block, now -> if (block.by == Breaker.PLAYER) broke(block, now) }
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
        learned[dig.block] = ticks(dig.stages)
            ?: if (dig.stages.last() == STAGES - 1) ((now - dig.at).toDouble() / clock.wall(TICK_MILLIS) + 1).roundToInt() else return
    }

    /** @keep A dig of under 10 ticks sends each tick's stage once, as `10 * tick / ticks` rounded down, so 0, 2, 5 and 7 are a
     * 4-tick dig: 279 of 279 full digs in six captures. A longer one skips repeats, so it is timed once it reaches stage 9.
     * A block that breaks before its last stage, as when a perk breaks the one beside it, says nothing about the dig. */
    private fun ticks(stages: List<Int>): Int? =
        stages.size.takeIf { count -> count < STAGES && stages.indices.all { stages[it] == STAGES * it / count } }

    /** @keep A block dug before in this session takes the ticks its last full dig took, which covers the tool, perks and
     * abilities the server applied. Otherwise the wiki's formula needs the player's Mining Speed. */
    fun ticksToSafe(block: String): Int? {
        val ticks = learned[block] ?: formula(block) ?: return null
        return (ticks - 2).coerceAtLeast(0) + room()
    }

    /** @keep A fixed 200 ms lead was too much: in three captures the player moved 0 to 5 ticks after the tint turned, 2 at the
     * median. So the lead is the player's own reaction, from the tint turning to the next block's start, measured while the
     * switch is off too. It takes the 10th percentile in whole ticks, rounded down, since a move a tick early mostly loses
     * the block, and none until 10 moves are in. A move over 600 ms after the tint was not a reaction to it. */
    private val reactions by feature.session { ArrayDeque<Long>() }

    val lead: Int get() {
        if (!reaction.value || reactions.size < MIN_REACTIONS) return 0
        return (reactions.sorted()[reactions.size / 10] / TICK_MILLIS).toInt()
    }

    fun reacted(millis: Long) {
        if (millis !in 0..MAX_REACTION_MILLIS) return
        reactions.addLast(millis)
        if (reactions.size > REACTIONS) reactions.removeFirst()
    }

    fun answered(millis: Long) {
        lags.addLast(millis)
        if (lags.size > LAGS) lags.removeFirst()
    }

    private fun room(): Int {
        if (lags.size < MIN_LAGS) return 1
        val sorted = lags.sorted()
        val late = sorted[sorted.size * 9 / 10] - sorted[sorted.size / 2] - SLACK_MILLIS
        return ((late + TICK_MILLIS - 1) / TICK_MILLIS).toInt().coerceAtLeast(0)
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
        const val SLACK_MILLIS = 40L
        const val REACTIONS = 40
        const val MIN_REACTIONS = 10
        const val MAX_REACTION_MILLIS = 600L
    }
}
