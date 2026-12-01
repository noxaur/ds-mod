package io.github.noxaur.dragen.gametest

import io.github.noxaur.dragen.core.capture.JournalRecord
import io.github.noxaur.dragen.core.capture.RawRecord
import io.github.noxaur.dragen.core.capture.eventTypes
import io.github.noxaur.dragen.core.feature.hud.performancestats.PerformanceStats
import io.github.noxaur.dragen.core.feature.mining.breaksignal.BreakSignal
import io.github.noxaur.dragen.debug.DragenDebug
import io.github.noxaur.dragen.edge.DragenClient
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundTabListPacket
import net.minecraft.world.item.MapItem
import net.minecraft.world.phys.BlockHitResult
import org.lwjgl.glfw.GLFW
import java.nio.file.Path
import kotlin.io.path.readLines
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class CaptureTest : FabricClientGameTest {
    private val expected = listOf(
        "system" to "RARE DROP!",
        "world" to "{}",
        "left" to "{}",
        "chat" to "Hello from the server",
        "hud" to "Eyes: 0/8",
        "metrics" to "dragon-timer",
        "actionbar" to "Mana 100",
        "title" to "Fight",
        "sidebar" to "Coins",
        // @keep The server blanks the line's name and puts its text in the team, as dragsim.co does.
        "sidebar" to "\"plain\":\"Purse: 531\"",
        "bossbars" to "Young Dragon",
        "container" to "\"size\":46",
        "slot" to "Aspect of the Test",
        "itemcomponents" to "dragsim:epic",
        "entities" to "Hologram",
        "entities" to "minecraft:dragon_head",
        "sound" to "minecraft:entity.ender_dragon.growl",
        "particles" to "minecraft:flame",
        "block" to "minecraft:end_portal_frame[eye=true",
        "block" to "\"was\":\"minecraft:end_stone\"",
        "breaking" to "\"progress\":5",
        "levelevent" to "\"block\":\"minecraft:end_stone\"",
        "digging" to "\"destroying\":true",
        "action" to "\"action\":\"START_DESTROY_BLOCK\"",
        "look" to "\"yaw\":",
        "crack" to "\"stage\":3",
        "broken" to "\"block\":\"minecraft:obsidian\"",
        "tablist" to "\"rows\"",
        "tabheader" to "dragsim.co",
        "status" to "\"health\"",
        "swing" to "ASPECT_OF_THE_TEST",
        "use" to "Aspect of the Test",
        "death" to "Victim",
        "head" to "\"y\":",
        "seen" to "Test Pet",
        "seen" to "☠ Test Horror I 3M/3M❤",
        "renamed" to "☠ Test Horror I 2M/3M❤",
        "gone" to "\"id\":",
        "hit" to "minecraft:husk",
        "click" to "\"slot\":36",
        "unload" to "Leaver",
        "unload" to "Victim",
        "skulls" to "DsHead",
        "skulls" to "rotation=4",
        "skulls" to "textures",
        "blockstates" to "minecraft:obsidian",
        "blockstates" to "minecraft:stone_button",
        "entities" to "Quiz Label",
        "floating" to "Quiz Label",
        "entities" to "minecraft:silverfish",
        "entities" to "\"glowing\":true",
        "entities" to "minecraft:filled_map",
        "map" to "\"colors\"",
        "time" to "gameTime",
        "motion" to "\"entity\":\"self\"",
        "ping" to "millis",
        "fps" to "\"fps\"",
        "feed.journal" to "\"format\":1",
        "feed.watch" to "minecraft:end_portal_frame",
        "feed.clock.time" to "gameTime",
        "feed.clock.tick" to "gameTime",
        "feed.clock.clear" to "{}",
        "feed.block" to "minecraft:end_portal_frame[eye=true",
        "feed.chat" to "RARE DROP!",
        "feed.self" to "\"name\"",
        "feed.tablist" to "\"rows\"",
        "feed.sidebar" to "Purse: 531",
        "feed.bossbars" to "Young Dragon",
        "feed.entities" to "minecraft:small_fireball",
        "feed.tick" to "{}",
        "feed.forget" to "\"area\"",
        "feed.world" to "{}",
    )

    override fun runTest(context: ClientGameTestContext) {
        val unchecked = eventTypes + RawRecord.entries.map { it.type } + JournalRecord.serializer().descriptor.getElementDescriptor(1).elementNames - expected.map { it.first }.toSet() - RawRecord.STEP.type -
            JournalRecord.Repeat.serializer().descriptor.serialName
        check(unchecked.isEmpty()) { "No check for the capture types $unchecked. Make the server send each one here, and add what its line must hold to `expected`." }
        lateinit var file: Path
        context.worldBuilder().create().use { world ->
            var mapId = 0
            world.server.runOnServer<Nothing> { mapId = MapItem.create(it.overworld(), 0, 0, 0.toByte(), false, false).get(DataComponents.MAP_ID)!!.id() }
            listOf(
                """execute at @a run setblock ~3 ~ ~1 minecraft:player_head[rotation=4]{profile:{id:[I;1,2,3,4],name:"DsHead",properties:[{name:"textures",value:"eyJ0ZXh0dXJlcyI6e319"}]}}""",
                "execute at @a run setblock ~3 ~ ~2 minecraft:obsidian",
                "execute at @a run setblock ~3 ~ ~3 minecraft:stone_button[face=floor]",
            ).forEach(world.server::runCommand)
            context.waitTicks(40)
            context.runOnClient<Nothing> {
                DragenClient.feature<PerformanceStats>().feature.enabled = true
                DragenClient.feature<BreakSignal>().feature.enabled = true
            }
            file = context.computeOnClient<Path, Nothing> { DragenDebug.toggleCapture(it, wide = true)!! }
            context.enterTheEnd()
            listOf(
                """scoreboard objectives add ds dummy "Dragon Sim"""",
                "scoreboard objectives setdisplay sidebar ds",
                "scoreboard players set Coins ds 5",
                "team add ds_line",
                """team modify ds_line prefix {"text":"Purse: "}""",
                """team modify ds_line suffix {"text":"531"}""",
                "team join ds_line Purse",
                "scoreboard players set Purse ds 4",
                "scoreboard players display name Purse ds \"\"",
                """bossbar add ds:dragon "Young Dragon"""",
                "bossbar set ds:dragon players @a",
                """title @a actionbar "Mana 100"""",
                """title @a title "Fight"""",
                """give @a diamond_sword[custom_name="Aspect of the Test",tooltip_style="dragsim:epic",custom_data={item_data:{item_id:"ASPECT_OF_THE_TEST"}}]""",
                """execute at @a run summon armor_stand ~ ~ ~ {CustomName:"Hologram",CustomNameVisible:1b,equipment:{head:{id:"minecraft:dragon_head"}}}""",
                "execute at @a run playsound minecraft:entity.ender_dragon.growl master @a",
                "execute at @a run particle minecraft:flame ~ ~1 ~ 0 0 0 0 5 force",
                "execute at @a run setblock ~2 ~ ~ minecraft:end_portal_frame[eye=true]",
                "execute at @a run setblock ~4 ~ ~ minecraft:end_stone",
                "execute at @a run setblock ~5 ~ ~ minecraft:end_stone",
                "execute at @a run setblock ~-3 ~ ~1 minecraft:player_head",
                """execute at @a run summon text_display ~ ~2 ~ {text:"Quiz Label"}""",
                "execute at @a run summon small_fireball ~ ~4 ~3",
                "execute at @a run summon silverfish ~-2 ~ ~ {NoAI:1b,Glowing:1b}",
                """execute at @a run summon item_frame ~ ~ ~4 {Facing:3b,Item:{id:"minecraft:filled_map",count:1,components:{"minecraft:map_id":$mapId}}}""",
                """execute at @a run summon armor_stand ~1 ~ ~ {CustomName:"[Lvl 100] Test Pet",Invisible:1b,NoGravity:1b,equipment:{head:{id:"minecraft:player_head"}}}""",
                """execute at @a run summon pig ~ ~ ~-3 {CustomName:"Victim",NoAI:1b,Silent:1b}""",
                """execute at @a run summon pig ~ ~ ~-4 {CustomName:"Leaver",NoAI:1b,Silent:1b}""",
                """execute at @a run summon zombie ~ ~ ~-6 {CustomName:"☠ Test Horror I 3M/3M❤",NoAI:1b,Silent:1b}""",
                """tellraw @a "RARE DROP!"""",
                "say Hello from the server",
            ).forEach(world.server::runCommand)
            world.eggSpawns()
            context.waitTicks(20)
            listOf(
                "kill @e[name=Victim]",
                "execute as @e[name=Leaver] run tp @s ~ ~ ~5000",
                """execute as @e[type=zombie] run data modify entity @s CustomName set value "☠ Test Horror I 2M/3M❤"""",
            ).forEach(world.server::runCommand)
            context.waitTicks(5)
            world.server.runCommand("kill @e[type=zombie]")
            world.server.runCommand("execute at @a run setblock ~4 ~ ~ air destroy")
            // @keep Another player's crack reaches everyone but the breaker, so an id no player has stands in for one.
            world.server.runOnServer<Nothing> { server ->
                val player = server.player
                player.level().destroyBlockProgress(-7, player.blockPosition().offset(4, 0, 0), 5)
            }
            world.server.runCommand("execute as @a at @s anchored eyes positioned ^ ^ ^2 run summon husk ~ ~-1 ~ {NoAI:1b,Silent:1b}")
            context.waitTicks(5)
            context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT)
            context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT)
            context.openInventory()
            context.hoverSlot(36)
            context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT)
            context.runOnClient<Nothing> { it.player!!.closeContainer() }
            world.server.runCommand("execute as @e[type=husk] run tp @s ~ ~ ~5000")
            world.server.runCommand("execute as @e[name=Hologram] run tp @s ~ ~ ~-5000")
            world.server.runCommand("gamemode survival @a")
            world.server.runCommand("execute as @a at @s anchored eyes positioned ^ ^ ^2 run setblock ~ ~ ~ minecraft:obsidian")
            context.waitTicks(2)
            context.input.holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT)
            context.waitTicks(3)
            val dug = context.computeOnClient<BlockHitResult, Nothing> { it.hitResult as BlockHitResult }.blockPos
            world.server.runOnServer<Nothing> { it.player.level().destroyBlockProgress(-7, dug, 3) }
            context.waitTicks(7)
            context.input.releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT)
            // @keep dragsim.co shows a mined block as bedrock, so the block the player was digging becomes it.
            world.server.runCommand("execute as @a at @s anchored eyes positioned ^ ^ ^2 run setblock ~ ~ ~ minecraft:bedrock")
            world.server.runCommand("execute at @a run setblock ~5 ~ ~ minecraft:bedrock")
            context.waitTicks(2)
            // @keep Pickobulus is a right click on a block, and the server breaks the blocks around it a few ticks later.
            world.server.runCommand("execute as @a at @s anchored eyes positioned ^ ^ ^2 run fill ~ ~ ~ ~ ~1 ~ minecraft:end_stone")
            context.waitTicks(2)
            context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT)
            world.server.runCommand("execute as @a at @s anchored eyes positioned ^ ^ ^2 run setblock ~ ~1 ~ minecraft:bedrock")
            context.waitTicks(2)
            context.runOnClient<Nothing> { it.player!!.yRot += 10f }
            world.server.runOnServer<Nothing> { it.playerList.broadcastAll(ClientboundTabListPacket(Component.literal("Dragon Sim"), Component.literal("dragsim.co"))) }
            context.waitTicks(40)
            // @keep Leaving the chunks behind unloads them, which the dragon feed is told as a forgotten area.
            world.server.runCommand("tp @a ~ ~ ~10000")
            context.waitTicks(20)
            world.server.runCommand("execute in minecraft:the_nether run tp @a 0 100 0")
            context.waitTicks(20)
        }
        // @keep Fabric reports leaving the world on the network thread, and the features hear it at the end of the next client tick.
        context.waitTick()
        var said: String? = null
        context.runOnClient<Nothing> { client -> DragenDebug.toggleCapture(client) { said = it } }
        context.waitFor { said != null }
        context.runOnClient<Nothing> {
            DragenClient.feature<PerformanceStats>().feature.enabled = false
            DragenClient.feature<BreakSignal>().feature.enabled = false
        }
        check(said == "Capture saved: $file") { "The capture ended with '$said'" }

        val events = file.readLines().map { Json.parseToJsonElement(it).jsonObject }
        val byType = events.groupBy({ it.getValue("type").jsonPrimitive.content }, { it.getValue("data").toString() })
        expected.forEach { (type, part) ->
            check(byType[type].orEmpty().any { part in it }) {
                "No '$type' event containing $part. Got: ${byType[type]}"
            }
        }
        val broken = byType["broken"].orEmpty()
        val expected = mapOf("\"block\":\"minecraft:obsidian\",\"x\":0,\"y\":-59," to "PLAYER", "\"x\":0,\"y\":-58," to "WITH_PLAYER", "\"x\":5," to "OTHER")
        check(expected.all { (at, by) -> broken.any { at in it && "\"by\":\"$by\"" in it } }) {
            "The block the player dug should break by PLAYER, the one beside the block they right-clicked WITH_PLAYER, and the other OTHER: $broken"
        }
        check(byType["death"].orEmpty().none { "Leaver" in it }) { "The mob that left was recorded as dead: ${byType["death"]}" }
        check(byType["unload"].orEmpty().none { "Leaver" in it && "KILLED" in it }) { "The mob that left was recorded as killed: ${byType["unload"]}" }
    }
}
