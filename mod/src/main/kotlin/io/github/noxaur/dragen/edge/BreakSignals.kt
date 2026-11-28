package io.github.noxaur.dragen.edge

import io.github.noxaur.dragen.core.feature.Game
import io.github.noxaur.dragen.core.feature.mining.breaksignal.BreakSignal
import io.github.noxaur.dragen.core.game.Metrics
import io.github.noxaur.dragen.core.world.BoxStyle
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.Util
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult

private const val WIDTH = 2f

object BreakSignals {
    private lateinit var game: Game
    private lateinit var settings: BreakSignal

    fun bind(game: Game, settings: BreakSignal) {
        this.game = game
        this.settings = settings
        clear()
    }

    private var target: BlockPos? = null
    private var due = 0L
    private var digging: World.FrameBox? = null
    private var broken: World.FrameBox? = null
    private var rang = false

    /** @keep The game sends the start of a dig during the tick, so its end reads the new target within a millisecond of it. */
    fun register() {
        Ticks.end { client ->
            val hit = client.hitResult
            val level = client.level
            if (!settings.feature.runs || level == null || client.gameMode?.isDestroying != true || hit !is BlockHitResult || hit.type != HitResult.Type.BLOCK) {
                return@end clear()
            }
            if (hit.blockPos == target) return@end
            val pos = hit.blockPos.immutable()
            val state = level.getBlockState(pos)
            val due = settings.brokenAt(BuiltInRegistries.BLOCK.getKey(state.block).toString(), Util.getMillis()) ?: return@end clear()
            val shape = state.getShape(level, pos)
            val bounds = if (shape.isEmpty) AABB(pos) else shape.bounds().move(pos)
            target = pos
            this.due = due
            rang = false
            digging = World.FrameBox(bounds, settings.digging.value, BoxStyle.OUTLINE, WIDTH, false, null)
            broken = World.FrameBox(bounds, settings.broken.value, BoxStyle.OUTLINE, WIDTH, false, null)
        }
        LevelExtractionEvents.AFTER_BLOCK_OUTLINE_EXTRACTION.register { _, _ -> if (target != null) frame() }
    }

    private fun frame() {
        val client = Minecraft.getInstance()
        if (client.gui.screen() != null || client.gui.hud.isHidden) return
        game.metrics.time("breaksignal.frame", Metrics.FRAME) {
            val done = Util.getMillis() >= due
            if (done && !rang) {
                rang = true
                if (settings.sound.value) client.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1f))
            }
            (if (done) broken else digging)?.let(World::draw)
        }
    }

    private fun clear() {
        target = null
        digging = null
        broken = null
    }
}
