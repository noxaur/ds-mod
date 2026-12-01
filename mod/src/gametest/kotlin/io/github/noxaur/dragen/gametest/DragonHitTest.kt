package io.github.noxaur.dragen.gametest

import io.github.noxaur.dragen.api.activity.Activity
import io.github.noxaur.dragen.edge.DragenClient
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.Minecraft
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import kotlin.math.floor

class DragonHitTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        context.inWorld { world ->
            // @keep A dragon places its parts only while its AI runs, so it flies a few ticks before the game stops ticking it.
            world.commands("execute at @a run summon ender_dragon ~ ~10 ~10 {Silent:1b}")
            context.waitTicks(5)
            world.commands("tick freeze")
            context.waitTicks(5)
            val body = context.computeOnClient<Vec3, Nothing> { client ->
                client.level!!.entitiesForRendering().filterIsInstance<EnderDragon>().single().subEntities.single { it.name == "body" }.boundingBox.center
            }
            val (x, y, z) = Triple(floor(body.x).toInt(), floor(body.y - 3).toInt(), floor(body.z - 3.5).toInt())
            world.commands("setblock $x ${y - 1} $z minecraft:barrier", "tp @a ${x + 0.5} $y ${z + 0.5}")
            context.waitTicks(5)
            context.runOnClient<Nothing> { it.player!!.lookAt(EntityAnchorArgument.Anchor.EYES, body) }
            context.waitTicks(2)
            val aimed = context.computeOnClient<String?, Nothing> { Minecraft.getInstance().crosshairPickEntity?.javaClass?.simpleName }
            check(aimed == EnderDragonPart::class.java.simpleName) { "The crosshair should rest on a part of the dragon, it rests on $aimed" }
            check(context.computeOnClient<Activity?, Nothing> { DragenClient.game.api.activity } == null) { "The player did something before the hit" }
            context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT)
            context.waitTicks(2)
            val activity = context.computeOnClient<Activity?, Nothing> { DragenClient.game.api.activity }
            check(activity == Activity.Dragon) { "A hit on the dragon's part should put the player in Dragon, the API reads $activity" }
        }
    }
}
