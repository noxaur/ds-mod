package io.github.noxaur.dragen.edge

import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.feature.mining.breaksignal.BreakSignal
import io.github.noxaur.dragen.core.game.BlockCracked
import io.github.noxaur.dragen.core.game.Metrics
import io.github.noxaur.dragen.core.world.BoxStyle
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import java.util.IdentityHashMap

object BreakSignals {
    private lateinit var game: Game
    private lateinit var settings: BreakSignal
    private val ids = IdentityHashMap<Block, String>()

    fun bind(game: Game, settings: BreakSignal) {
        this.game = game
        this.settings = settings
        clear()
        last.forget()
    }

    private class Cracking {
        var pos: BlockPos? = null
        var block = ""
        var stage = -1

        fun forget() {
            pos = null
            stage = -1
        }
    }

    private var target: BlockPos? = null
    private var safe = -1
    private var ticks = 0L
    private var started = Long.MIN_VALUE
    private var waiting = false
    private var dug: Block? = null
    private var done = false
    private var digging: World.FrameBox? = null
    private var broken: World.FrameBox? = null
    private val now = Cracking()
    private val last = Cracking()

    /** @keep The game sends a dig's start during the tick, before the tick's end reads it. */
    fun sent(action: ServerboundPlayerActionPacket) {
        if (action.action != ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK || !settings.feature.runs || !Minecraft.getInstance().isSameThread) return
        if (action.pos != target) aim(Minecraft.getInstance().level ?: return, action.pos)
        waiting = now.stage < 0
        started = ticks + 1
        done = false
    }

    fun register() {
        Ticks.end { client ->
            ticks++
            val level = client.level
            if (!settings.feature.runs || level == null) {
                now.forget()
                last.forget()
                return@end clear()
            }
            val hit = client.hitResult
            if (client.gameMode?.isDestroying != true || hit !is BlockHitResult || hit.type != HitResult.Type.BLOCK) clear() else aim(level, hit.blockPos)
            val self = client.player?.id ?: return@end
            crack(level, self, now)
            crack(level, self, last)
            if (waiting && now.stage >= 0) {
                waiting = false
                settings.answered((ticks - started).toInt())
            }
            val pos = target
            if (pos != null && !done && (safe >= 0 && ticks - started >= safe || level.getBlockState(pos).block !== dug)) {
                done = true
                if (settings.sound.value) client.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1f))
            }
        }
        LevelExtractionEvents.AFTER_BLOCK_OUTLINE_EXTRACTION.register { _, _ -> if (target != null) frame() }
    }

    private fun aim(level: ClientLevel, at: BlockPos) {
        if (at == target) return
        val pos = at.immutable()
        val state = level.getBlockState(pos)
        val block = state.block.id
        val shape = state.getShape(level, pos)
        val bounds = if (shape.isEmpty) AABB(pos) else shape.bounds().move(pos)
        target = pos
        safe = settings.ticksToSafe(block) ?: -1
        started = Long.MIN_VALUE / 2
        dug = state.block
        done = false
        digging = World.FrameBox(bounds, settings.digging.value, BoxStyle.FILLED, 0f, false, null)
        broken = World.FrameBox(bounds, settings.broken.value, BoxStyle.FILLED, 0f, false, null)
        if (now.pos != null) {
            last.pos = now.pos
            last.block = now.block
            last.stage = now.stage
        }
        now.pos = pos
        now.block = block
        now.stage = -1
    }

    /** @keep The client keeps each crack stage the server sent, under the id of whoever digs, and the player's own dig leaves none on dragsim.co. */
    private fun crack(level: ClientLevel, self: Int, cracking: Cracking) {
        val pos = cracking.pos ?: return
        var stage = -1
        level.destructionProgress().get(pos.asLong())?.forEach { if (it.id != self && it.progress > stage) stage = it.progress }
        if (stage == cracking.stage) return
        cracking.stage = stage
        if (stage >= 0 && game.wants(BlockCracked::class.java)) game.post(System.currentTimeMillis(), BlockCracked(cracking.block, pos.x, pos.y, pos.z, stage))
    }

    private fun frame() {
        val client = Minecraft.getInstance()
        if (client.gui.screen() != null || client.gui.hud.isHidden) return
        game.metrics.time("breaksignal.frame", Metrics.FRAME) { (if (done) broken else digging)?.let(World::draw) }
    }

    private fun clear() {
        target = null
        digging = null
        broken = null
    }

    private val Block.id: String get() = ids.getOrPut(this) { BuiltInRegistries.BLOCK.getKey(this).toString() }
}
