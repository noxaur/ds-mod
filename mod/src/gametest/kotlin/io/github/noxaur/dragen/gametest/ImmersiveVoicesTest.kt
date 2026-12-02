package io.github.noxaur.dragen.gametest

import io.github.noxaur.dragen.api.Vec3
import io.github.noxaur.dragen.core.feature.Voice
import io.github.noxaur.dragen.core.feature.end.dragon.immersivevoices.ImmersiveVoices
import io.github.noxaur.dragen.core.ui.SettingsTabs
import io.github.noxaur.dragen.edge.DragenClient
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.sounds.SoundEventListener
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource

class ImmersiveVoicesTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        context.inWorld {
            context.runOnClient<Nothing> { client ->
                for (name in ImmersiveVoices.VOICED) {
                    val event = client.soundManager.getSoundEvent(Identifier.fromNamespaceAndPath("dragen", "voice.$name"))
                    checkNotNull(event) { "sounds.json has no voice for the $name dragon" }
                    for (take in 1..3) for (line in listOf("a", "b")) {
                        val clip = Identifier.fromNamespaceAndPath("dragen", "sounds/voice/$name/${take}_$line.ogg")
                        check(client.resourceManager.getResource(clip).isPresent) { "The jar is missing $clip" }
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
                DragenClient.game.messages += Voice(DragenClient.feature<ImmersiveVoices>().feature.id, "protector", at)
                DragenClient.game.messages += Voice(DragenClient.feature<ImmersiveVoices>().feature.id, "protector", at)
            }
            context.waitTicks(5)
            context.runOnClient<Nothing> { it.soundManager.removeListener(listener) }

            check(heard.size == 1) { "Expected the Protector to speak once, heard $heard" }
            val (event, source, clip, range) = heard.single().split(' ')
            check(event == "voice.protector") { "Played $event instead of the Protector's voice" }
            check(source == SoundSource.HOSTILE.toString()) { "The voice played under $source, not Hostile Creatures" }
            check(clip.startsWith("voice/protector/")) { "The voice resolved to $clip, not one of the Protector's lines" }
            // @keep A dragon hovers 30 to 60 blocks from the players under it, and a line Minecraft carries 16 blocks is silent there.
            check(range.toFloat() >= 96f) { "The voice carries $range blocks; set attenuation_distance in sounds.json" }

            SettingsSteps.open(context, SettingsTabs(SettingsSteps.at("The End")), reveal = "immersive-voices")
            context.takeScreenshot("immersive-voices-settings")
        }
    }
}
