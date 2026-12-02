package io.github.noxaur.dragen.edge

import io.github.noxaur.dragen.core.feature.Voice
import io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices.Room
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import org.lwjgl.openal.AL10
import org.lwjgl.openal.AL11
import org.lwjgl.openal.ALC10
import org.slf4j.LoggerFactory
import org.lwjgl.openal.EXTEfx.AL_AIR_ABSORPTION_FACTOR
import org.lwjgl.openal.EXTEfx.alAuxiliaryEffectSlotf
import org.lwjgl.openal.EXTEfx.AL_EFFECTSLOT_GAIN
import org.lwjgl.openal.EXTEfx.AL_EFFECT_ECHO
import org.lwjgl.openal.EXTEfx.AL_ECHO_SPREAD
import org.lwjgl.openal.EXTEfx.AL_ECHO_DAMPING
import org.lwjgl.openal.EXTEfx.AL_ECHO_FEEDBACK
import org.lwjgl.openal.EXTEfx.AL_ECHO_LRDELAY
import org.lwjgl.openal.EXTEfx.AL_ECHO_DELAY
import org.lwjgl.openal.EXTEfx.alAuxiliaryEffectSloti
import org.lwjgl.openal.EXTEfx.AL_AUXILIARY_SEND_FILTER
import org.lwjgl.openal.EXTEfx.AL_DIRECT_FILTER
import org.lwjgl.openal.EXTEfx.alEffectf
import org.lwjgl.openal.EXTEfx.alEffecti
import org.lwjgl.openal.EXTEfx.AL_EFFECT_REVERB
import org.lwjgl.openal.EXTEfx.AL_EFFECTSLOT_EFFECT
import org.lwjgl.openal.EXTEfx.AL_EFFECT_TYPE
import org.lwjgl.openal.EXTEfx.alFilterf
import org.lwjgl.openal.EXTEfx.alFilteri
import org.lwjgl.openal.EXTEfx.AL_FILTER_LOWPASS
import org.lwjgl.openal.EXTEfx.AL_FILTER_NULL
import org.lwjgl.openal.EXTEfx.AL_FILTER_TYPE
import org.lwjgl.openal.EXTEfx.alGenAuxiliaryEffectSlots
import org.lwjgl.openal.EXTEfx.alGenEffects
import org.lwjgl.openal.EXTEfx.alGenFilters
import org.lwjgl.openal.EXTEfx.AL_LOWPASS_GAIN
import org.lwjgl.openal.EXTEfx.AL_LOWPASS_GAINHF
import org.lwjgl.openal.EXTEfx.AL_REVERB_DECAY_TIME
import org.lwjgl.openal.EXTEfx.AL_REVERB_GAIN
import org.lwjgl.openal.EXTEfx.AL_REVERB_GAINHF
import org.lwjgl.openal.EXTEfx.AL_REVERB_LATE_REVERB_DELAY
import org.lwjgl.openal.EXTEfx.AL_REVERB_MAX_LATE_REVERB_DELAY
import org.lwjgl.openal.EXTEfx.AL_REVERB_REFLECTIONS_DELAY
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** @keep Each line a speaker says is one sound event in `sounds.json`, with its takes, so the game picks a take at random, and a speaker never talks over itself. The client hears a line as far as its `attenuation_distance` there, and ignores an event's own range. */
object Voices {
    private val events = HashMap<String, SoundEvent>()
    private val speaking = HashMap<String, SoundInstance>()

    fun play(voice: Voice) {
        val client = Minecraft.getInstance()
        val sounds = client.soundManager
        speaking[voice.speaker]?.let { if (sounds.isActive(it)) return }
        val id = "voice.${voice.speaker}.${voice.line}"
        val event = events.getOrPut(id) { SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("dragen", id)) }
        // @keep The server plays the dragon's flaps and growls under Friendly Creatures, so its voice follows that slider.
        val line = SimpleSoundInstance(event, SoundSource.NEUTRAL, 1f, 1f, RandomSource.create(), voice.at.x, voice.at.y, voice.at.z)
        speaking[voice.speaker] = line
        sounds.play(line)
        val handle = sounds.soundEngine.instanceToChannel[line] ?: return
        val level = client.level ?: return
        val at = Vec3(voice.at.x, voice.at.y, voice.at.z)
        val room = room(level, at, client.gameRenderer.mainCamera().position())
        handle.execute { channel -> Effects.apply(channel.source, room) }
    }

    fun room(level: Level, at: Vec3, listener: Vec3): Room =
        Room.of(RAYS.map { ray -> echo(level, at, at.add(ray.scale(Room.REACH_BLOCKS))) }, walls(level, at, listener))

    private fun echo(level: Level, from: Vec3, to: Vec3): Double? {
        val hit = level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
        return if (hit.type == HitResult.Type.MISS) null else hit.location.distanceTo(from)
    }

    private fun walls(level: Level, from: Vec3, to: Vec3): Int {
        val steps = (from.distanceTo(to) / STEP).toInt()
        val seen = HashSet<BlockPos>()
        for (i in 1 until steps) {
            val pos = BlockPos.containing(from.lerp(to, i.toDouble() / steps))
            if (pos !in seen && level.getBlockState(pos).isSolidRender) seen += pos
        }
        return seen.size
    }

    /** @keep Even directions over a sphere, by the golden angle, so no side of the speaker counts twice. */
    private val RAYS: List<Vec3> = List(24) { i ->
        val y = 1 - 2 * (i + 0.5) / 24
        val r = sqrt(1 - y * y)
        val turn = PI * (3 - sqrt(5.0)) * i
        Vec3(r * cos(turn), y, r * sin(turn))
    }

    private const val STEP = 0.25
}

/** @keep OpenAL's effects extension, which the OpenAL Soft that Minecraft ships always has, with two effect sends a source: one for the reverb, one for the echo. A new device, after the player picks another output, gets new effect objects. Minecraft deletes a source when its sound ends, so nothing set on one reaches another sound. */
internal object Effects {
    private val log = LoggerFactory.getLogger("dragen")

    private var context = 0L
    private var slot = 0
    private var reverb = 0
    private var echoSlot = 0
    private var echo = 0
    private var muffle = 0

    fun apply(source: Int, room: Room) {
        if (!ready()) return
        AL10.alGetError()
        alEffectf(reverb, AL_REVERB_DECAY_TIME, room.decaySeconds)
        alEffectf(reverb, AL_REVERB_GAIN, room.reverb)
        alEffectf(reverb, AL_REVERB_REFLECTIONS_DELAY, room.delaySeconds)
        alEffectf(reverb, AL_REVERB_LATE_REVERB_DELAY, (room.delaySeconds * 1.5f).coerceAtMost(AL_REVERB_MAX_LATE_REVERB_DELAY))
        alAuxiliaryEffectSloti(slot, AL_EFFECTSLOT_EFFECT, reverb)
        alEffectf(echo, AL_ECHO_DELAY, room.echoSeconds)
        alEffectf(echo, AL_ECHO_LRDELAY, room.echoSpreadSeconds)
        alEffectf(echo, AL_ECHO_FEEDBACK, room.repeats)
        alAuxiliaryEffectSloti(echoSlot, AL_EFFECTSLOT_EFFECT, echo)
        alAuxiliaryEffectSlotf(echoSlot, AL_EFFECTSLOT_GAIN, room.echo)
        alFilterf(muffle, AL_LOWPASS_GAIN, room.level)
        alFilterf(muffle, AL_LOWPASS_GAINHF, room.clarity)
        AL11.alSource3i(source, AL_AUXILIARY_SEND_FILTER, slot, 0, AL_FILTER_NULL)
        AL11.alSource3i(source, AL_AUXILIARY_SEND_FILTER, echoSlot, 1, AL_FILTER_NULL)
        AL10.alSourcei(source, AL_DIRECT_FILTER, muffle)
        AL10.alSourcef(source, AL_AIR_ABSORPTION_FACTOR, AIR)
        AL10.alGetError().takeIf { it != AL10.AL_NO_ERROR }?.let { log.warn("OpenAL refused a voice's room {}: error {}", room, it) }
    }

    private fun ready(): Boolean {
        val current = ALC10.alcGetCurrentContext()
        if (current == 0L) return false
        if (current == context) return slot != 0
        context = current
        slot = 0
        if (!ALC10.alcIsExtensionPresent(ALC10.alcGetContextsDevice(current), "ALC_EXT_EFX")) return false
        reverb = alGenEffects().also { alEffecti(it, AL_EFFECT_TYPE, AL_EFFECT_REVERB) }
        alEffectf(reverb, AL_REVERB_GAINHF, 0.8f)
        muffle = alGenFilters().also { alFilteri(it, AL_FILTER_TYPE, AL_FILTER_LOWPASS) }
        echo = alGenEffects().also { alEffecti(it, AL_EFFECT_TYPE, AL_EFFECT_ECHO) }
        alEffectf(echo, AL_ECHO_DAMPING, 0.6f)
        alEffectf(echo, AL_ECHO_SPREAD, -0.6f)
        slot = alGenAuxiliaryEffectSlots()
        echoSlot = alGenAuxiliaryEffectSlots()
        return true
    }

    /** @keep Twice the air's own damping: a dragon 60 blocks off loses about 6 dB of its treble, so it sounds far, not just quiet. */
    const val AIR = 2f
}
