package io.github.noxaur.dragen.gametest

import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.core.feature.Voice
import io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices.ImmersiveVoices
import io.github.noxaur.dragen.core.ui.SettingsTabs
import io.github.noxaur.dragen.edge.DragenClient
import io.github.noxaur.dragen.edge.Effects
import io.github.noxaur.dragen.edge.Voices
import java.util.concurrent.atomic.AtomicReference
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.minecraft.client.resources.sounds.SoundInstance
import org.lwjgl.openal.AL10
import org.lwjgl.openal.EXTEfx
import net.minecraft.world.phys.Vec3 as MinecraftVec3
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.sounds.SoundEventListener
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource

class ImmersiveVoicesTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        context.inWorld {
            context.runOnClient<Nothing> { client ->
                for (name in ImmersiveVoices.VOICED) {
                    for (line in ImmersiveVoices.LINES.values) {
                        val event = client.soundManager.getSoundEvent(Identifier.fromNamespaceAndPath("dragen", "voice.$name.$line"))
                        checkNotNull(event) { "sounds.json has no $line line for the $name dragon" }
                        for (take in 1..3) {
                            val clip = Identifier.fromNamespaceAndPath("dragen", "sounds/voice/$name/${line}_$take.ogg")
                            check(client.resourceManager.getResource(clip).isPresent) { "The jar is missing $clip" }
                        }
                    }
                }
            }

            val heard = ArrayList<String>()
            val listener = SoundEventListener { sound, _, range -> if (sound.identifier.namespace == "dragen") heard += "${sound.identifier.path} ${sound.source} ${sound.sound?.location?.path} $range" }
            context.runOnClient<Nothing> { client ->
                client.soundManager.addListener(listener)
                val player = client.player!!
                val at = Vec3(player.x, player.y + 20, player.z)
                // @keep Two lines in one tick: the second starts while the first plays, so the Protector must not talk over itself.
                DragenClient.game.messages += Voice(DragenClient.feature<ImmersiveVoices>().feature.id, "protector", "thunder", at)
                DragenClient.game.messages += Voice(DragenClient.feature<ImmersiveVoices>().feature.id, "protector", "thunder", at)
            }
            context.waitTicks(5)
            context.runOnClient<Nothing> { it.soundManager.removeListener(listener) }

            check(heard.size == 1) { "Expected the Protector to speak once, heard $heard" }
            val (event, source, clip, range) = heard.single().split(' ')
            check(event == "voice.protector.thunder") { "Played $event instead of the Protector's thunder line" }
            check(source == SoundSource.NEUTRAL.toString()) { "The voice played under $source, not Friendly Creatures, the slider of the dragon's flaps" }
            check(clip.startsWith("voice/protector/thunder_")) { "The voice resolved to $clip, not one of the Protector's thunder takes" }
            // @keep A dragon hovers 30 to 60 blocks from the players under it, and a line Minecraft carries 16 blocks is silent there.
            check(range.toFloat() >= 96f) { "The voice carries $range blocks; set attenuation_distance in sounds.json" }

            it.standOnStone()
            it.server.runCommand("fill -8 140 -8 8 156 8 stone hollow")
            context.waitTicks(20)
            val inBox = MinecraftVec3(0.5, 148.0, 0.5)
            val inAir = MinecraftVec3(40.5, 148.0, 40.5)
            context.runOnClient<Nothing> { client ->
                val level = client.level!!
                val ear = client.gameRenderer.mainCamera().position()
                val start = System.nanoTime()
                val boxed = Voices.room(level, inBox, ear)
                val took = (System.nanoTime() - start) / 1_000
                val open = Voices.room(level, inAir, ear)
                println("ImmersiveVoicesTest: a room took $took µs; boxed $boxed; open $open")
                check(boxed.decaySeconds > open.decaySeconds && boxed.reverb > open.reverb) { "A dragon in a stone box rang no longer or louder than one in open air: $boxed against $open" }
                check(boxed.echo > 0f && boxed.echoSeconds > 0f) { "A dragon in a stone box heard no echo off its walls: $boxed" }
                check(boxed.clarity < open.clarity) { "The box's floor between the dragon and the player left its treble: $boxed against $open" }
            }

            val lines = ArrayList<SoundInstance>()
            val started = SoundEventListener { sound, _, _ -> if (sound.identifier.path == "voice.young.fireball") lines += sound }
            context.runOnClient<Nothing> { client ->
                client.soundManager.addListener(started)
                DragenClient.game.messages += Voice(DragenClient.feature<ImmersiveVoices>().feature.id, "young", "fireball", Vec3(inBox.x, inBox.y, inBox.z))
            }
            context.waitTicks(5)
            val air = AtomicReference<Float>()
            context.runOnClient<Nothing> { client ->
                client.soundManager.removeListener(started)
                val handle = checkNotNull(client.soundManager.soundEngine.instanceToChannel[lines.single()]) { "The Young Dragon's line never got a channel" }
                handle.execute { channel -> air.set(AL10.alGetSourcef(channel.source, EXTEfx.AL_AIR_ABSORPTION_FACTOR)) }
            }
            context.waitTicks(2)
            check(air.get() == Effects.AIR) { "OpenAL damps the Young Dragon's line by ${air.get()} of the air, not ${Effects.AIR}" }

            SettingsSteps.open(context, SettingsTabs(SettingsSteps.at("The End")), reveal = "immersive-voices")
            context.takeScreenshot("immersive-voices-settings")
        }
    }
}
