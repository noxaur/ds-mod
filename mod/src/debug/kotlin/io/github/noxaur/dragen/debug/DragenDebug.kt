package io.github.noxaur.dragen.debug

import com.mojang.brigadier.arguments.StringArgumentType
import io.github.noxaur.dragen.debug.archive.PacketArchive
import io.github.noxaur.dragen.debug.dragon.DevOverlays
import io.github.noxaur.dragen.core.catalog.Catalog
import io.github.noxaur.dragen.core.game.Drop
import io.github.noxaur.dragen.edge.Hooks
import io.github.noxaur.dragen.core.brief.Brief
import io.github.noxaur.dragen.edge.capture.CaptureSession
import io.github.noxaur.dragen.edge.capture.Recorder
import io.github.noxaur.dragen.edge.capture.Recording
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.nio.file.Path

object DragenDebug : ClientModInitializer {
    private var capture: CaptureSession? = null

    fun briefName(): String? = Recording.name()

    fun toggleCapture(client: Minecraft, wide: Boolean = false, say: (String) -> Unit = {}): Path? {
        capture?.let { own ->
            capture = null
            Recorder.stop(own) { whole -> client.execute { say(if (whole) "Capture saved: ${own.file}" else "Capture not fully written: ${own.file}") } }
            return own.file
        }
        if (Recorder.running || Recording.busy) {
            say("A brief is on. Finish it or type /dragen cancel, then start a capture.")
            return null
        }
        return Recorder.start(client.gameDirectory.toPath().resolve("dragen/captures"), wide).also { capture = it }.file.also { say("Capture started: $it") }
    }

    // @keep The chat screen closes after the command returns, so open on the next tick.
    private fun open(client: Minecraft, screen: () -> Screen): Int {
        client.schedule { client.setScreenAndShow(screen()) }
        return 1
    }

    override fun onInitializeClient() {
        JoinDragSim.register()
        DevOverlays.register()
        ClientTickEvents.END_CLIENT_TICK.register { PacketArchive.tick() }
        // @keep The window does not exist yet, and takes its title when it opens.
        System.getProperty("dragen.brief")?.let { Recording.startAtLaunch(Brief.read(Path.of(it))) }
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            DevOverlays.zones?.register(dispatcher)
            dispatcher.register(
                ClientCommands.literal("dscapture")
                    .executes { context ->
                        toggleCapture(context.source.client) { context.source.sendFeedback(Component.literal(it)) }
                        1
                    }
                    .then(
                        ClientCommands.literal("wide").executes { context ->
                            toggleCapture(context.source.client, wide = true) { context.source.sendFeedback(Component.literal(it)) }
                            1
                        },
                    ),
            )
            dispatcher.register(
                ClientCommands.literal("dsarchive")
                    .executes { context ->
                        context.source.sendFeedback(Component.literal(PacketArchive.status()))
                        1
                    }
                    .then(
                        ClientCommands.literal("off").executes { context ->
                            val file = PacketArchive.off()?.file
                            context.source.sendFeedback(Component.literal("The packet archive is off until the game restarts." + file?.let { " Kept $it" }.orEmpty()))
                            1
                        },
                    )
                    .then(
                        ClientCommands.literal("on").executes { context ->
                            PacketArchive.on()
                            context.source.sendFeedback(Component.literal("The packet archive starts again when you next join a server."))
                            1
                        },
                    ),
            )
            dispatcher.register(
                ClientCommands.literal("dscatalog").then(
                    ClientCommands.argument("item", StringArgumentType.greedyString()).executes { context ->
                        val asked = StringArgumentType.getString(context, "item")
                        val item = Drop.parse(asked)?.catalogName ?: asked
                        val catalog = DevOverlays.game?.catalog ?: Catalog.EMPTY
                        val known = if (catalog.knows(item)) "is" else "is not"
                        context.source.sendFeedback(Component.literal("$item $known among the catalog's ${catalog.items.size} items"))
                        1
                    },
                ),
            )
            dispatcher.register(
                ClientCommands.literal("dskit")
                    .executes { context ->
                        open(context.source.client) { KitGalleryScreen() }
                    }
                    .apply {
                        for (page in SettingsGalleryScreen.Page.entries) {
                            then(
                                ClientCommands.literal(page.name.lowercase()).executes { context ->
                                    open(context.source.client) { SettingsGalleryScreen(Hooks.hud, page) }
                                },
                            )
                        }
                    },
            )
        }
    }
}
