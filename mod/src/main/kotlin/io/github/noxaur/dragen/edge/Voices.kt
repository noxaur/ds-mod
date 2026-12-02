package io.github.noxaur.dragen.edge

import io.github.noxaur.dragen.core.feature.Voice
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource

/** @keep Each speaker's lines are one sound event in `sounds.json`, so the game picks a line at random, and a speaker never talks over itself. The client hears a line as far as its `attenuation_distance` there, and ignores an event's own range. */
object Voices {
    private val events = HashMap<String, SoundEvent>()
    private val speaking = HashMap<String, SoundInstance>()

    fun play(voice: Voice) {
        val sounds = Minecraft.getInstance().soundManager
        speaking[voice.speaker]?.let { if (sounds.isActive(it)) return }
        val event = events.getOrPut(voice.speaker) { SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("dragen", "voice.${voice.speaker}")) }
        val line = SimpleSoundInstance(event, SoundSource.HOSTILE, 1f, 1f, RandomSource.create(), voice.at.x, voice.at.y, voice.at.z)
        speaking[voice.speaker] = line
        sounds.play(line)
    }
}
