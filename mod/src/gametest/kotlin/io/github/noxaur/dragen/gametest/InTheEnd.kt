package io.github.noxaur.dragen.gametest

import io.github.noxaur.dragen.core.game.ServerSpan
import io.github.noxaur.dragen.core.game.ServerText
import io.github.noxaur.dragen.core.game.TabList
import io.github.noxaur.dragen.edge.DragenClient
import io.github.noxaur.dragen.edge.Hud
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext
import com.mojang.authlib.GameProfile
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ClientInformation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import java.util.EnumSet
import java.util.UUID

/** @keep A local world's tab list names no area. */
fun ClientGameTestContext.enterTheEnd() {
    waitTicks(6)
    runOnClient<Nothing> {
        DragenClient.game.post(System.currentTimeMillis(), TabList(listOf(ServerText(ServerSpan("Area: The End")))))
    }
}

const val DRAGON_TIMER = "dragon-timer"

/** @keep A tab list entry borrows a real connection, because the packet reads the latency from it. */
class Listed(server: MinecraftServer, name: String, var display: String?, private val order: Int = 0, private val mode: GameType = GameType.SURVIVAL) :
    ServerPlayer(server, server.overworld(), GameProfile(UUID.randomUUID(), name), ClientInformation.createDefault()) {
    init {
        connection = server.player.connection
    }

    override fun getTabListDisplayName(): Component? = display?.let(Component::literal)

    override fun getTabListOrder() = order

    override fun gameMode() = mode
}

fun TestSingleplayerContext.addTabRow(name: String, display: String): Listed = server.computeOnServer<Listed, Nothing> { server ->
    Listed(server, name, display).also { server.playerList.broadcastAll(ClientboundPlayerInfoUpdatePacket(EnumSet.of(Action.ADD_PLAYER, Action.UPDATE_LISTED, Action.UPDATE_DISPLAY_NAME), listOf(it))) }
}

fun TestSingleplayerContext.setTabRow(row: Listed, display: String) {
    row.display = display
    server.runOnServer<Nothing> { it.playerList.broadcastAll(ClientboundPlayerInfoUpdatePacket(Action.UPDATE_DISPLAY_NAME, row)) }
}

fun forgetHudPlace(id: String) {
    DragenClient.settings.hud.positions.value -= id
}

fun ClientGameTestContext.inWorldWithoutTimerPlace(test: (TestSingleplayerContext) -> Unit) = worldBuilder().create().use { world ->
    forgetHudPlace(DRAGON_TIMER)
    test(world)
}

fun TestSingleplayerContext.eggSpawns() = server.runCommand("""tellraw @a "§5✦ §dThe Egg has Spawned!"""")

fun ClientGameTestContext.showDragonTimer(world: TestSingleplayerContext): Listed {
    world.addTabRow("!area", "Area: The End")
    val eyes = world.addTabRow("!eyes", "Eyes Placed: 0/8")
    waitUntil("the dragon timer is on the HUD") { Hud.find(DRAGON_TIMER) != null }
    return eyes
}

fun ClientGameTestContext.readout(id: String) = computeOnClient<List<String>, Nothing> {
    DragenClient.game.readouts.single { it.feature.id == id }.hud?.rows?.map { row -> row.text.plain } ?: emptyList()
}
