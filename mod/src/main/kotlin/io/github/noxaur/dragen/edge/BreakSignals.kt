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
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket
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
    private var bounds: AABB? = null
    private val due: Int get() = if (safe < 0) -1 else (safe - settings.lead).coerceAtLeast(0)
    private var ticks = 0L
    private var started = Long.MIN_VALUE
    private var waiting = false
    private var sentAt = 0L
    private var dug: Block? = null
    private var done = false
    private var shownAt = 0L
    private var digging: World.FrameBox? = null
    private var broken: World.FrameBox? = null
    private val now = Cracking()
    private val last = Cracking()

    /** @keep The game sends a dig's start during the tick, before the tick's end reads it. */
    fun sent(action: ServerboundPlayerActionPacket) {
        if (action.action != ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK || !settings.feature.runs || !Minecraft.getInstance().isSameThread) return
        if (action.pos != target) aim(Minecraft.getInstance().level ?: return, action.pos)
        waiting = now.stage < 0
        sentAt = System.currentTimeMillis()
        started = ticks + 1
        done = false
        shownAt = 0L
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
            val pos = target
            if (pos != null && !done && (due >= 0 && ticks - started >= due || level.getBlockState(pos).block !== dug)) {
                done = true
                if (ticks > started && level.getBlockState(pos).block === dug) shownAt = System.currentTimeMillis()
                if (settings.sound.value) client.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1f))
            }
        }
        LevelExtractionEvents.AFTER_BLOCK_OUTLINE_EXTRACTION.register { _, _ -> if (target != null) frame() }
    }

    private fun aim(level: ClientLevel, at: BlockPos) {
        if (at == target) return
        if (shownAt > 0L) settings.reacted(System.currentTimeMillis() - shownAt)
        shownAt = 0L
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
        this.bounds = bounds
        digging = null
        broken = null
        if (now.pos != null) {
            last.pos = now.pos
            last.block = now.block
            last.stage = now.stage
        }
        now.pos = pos
        now.block = block
        now.stage = -1
    }

    /** @keep A tick-end poll of the client's crack stages missed one whenever two packets landed in one tick, so 0, 2, 5 and 7
     * read as 0 and 5 or 0 and 2, and the learned dig length swung from 2 to 6 ticks. Each packet carries every stage. */
    fun cracked(packet: ClientboundBlockDestructionPacket) {
        if (!settings.feature.runs) return
        val cracking = listOf(now, last).firstOrNull { it.pos == packet.pos } ?: return
        val stage = packet.progress.takeIf { it in 0 until STAGES } ?: -1
        if (stage == cracking.stage) return
        cracking.stage = stage
        if (stage < 0) return
        if (cracking === now && waiting) {
            waiting = false
            settings.answered(System.currentTimeMillis() - sentAt)
        }
        if (game.wants(BlockCracked::class.java)) game.post(System.currentTimeMillis(), BlockCracked(cracking.block, packet.pos.x, packet.pos.y, packet.pos.z, stage))
    }

    private fun frame() {
        val client = Minecraft.getInstance()
        if (client.gui.screen() != null || client.gui.hud.isHidden) return
        game.metrics.time("breaksignal.frame", Metrics.FRAME) {
            val bounds = bounds ?: return@time
            World.draw(
                if (done) fill(broken, bounds, settings.broken.value).also { broken = it }
                else fill(digging, bounds, settings.digging.value).also { digging = it },
            )
        }
    }

    private fun fill(cached: World.FrameBox?, bounds: AABB, color: Int) =
        cached?.takeIf { it.color == color } ?: World.FrameBox(bounds, color, BoxStyle.FILLED, 0f, false, null)

    private fun clear() {
        target = null
        shownAt = 0L
        bounds = null
        digging = null
        broken = null
    }

    private val Block.id: String get() = ids.getOrPut(this) { BuiltInRegistries.BLOCK.getKey(this).toString() }

    private const val STAGES = 10
}
