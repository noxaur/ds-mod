package io.github.noxaur.dragen.debug.archive

import io.github.noxaur.dragen.debug.mixin.ConnectionChannelAccessor
import io.github.noxaur.dragen.debug.mixin.HandshakeServerAccessor
import io.netty.buffer.ByteBuf
import io.netty.channel.Channel
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.SharedConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl
import net.minecraft.network.Connection
import net.minecraft.network.ConnectionProtocol
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.BundleDelimiterPacket
import net.minecraft.network.protocol.BundlePacket
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.exists
import kotlin.io.path.fileSize

/** @keep The game calls these in its order: frame and decoded on the Netty thread, then scheduled there, then handling, handled and tick on the client thread. */
class ArchiveSession(val writer: ArchiveWriter) {
    private val dispatch = Dispatch(lost = writer::lostNote)
    private var decoded: Any? = null
    private var netty: Thread? = null
    private var kept = false
    private var handling = -1

    fun frame(phase: String, bytes: ByteBuf) {
        netty = Thread.currentThread()
        kept = writer.frame(phase, bytes)
    }

    fun decoded(packet: Any) {
        decoded = packet
    }

    /** @keep The server in the same JVM schedules its own packets on its own threads, so only the thread that decoded this frame links it. */
    fun scheduled(packet: Any) {
        if (Thread.currentThread() !== netty) return
        val decoded = decoded ?: return
        this.decoded = null
        val lost = when {
            packet is BundlePacket<*> && decoded is BundleDelimiterPacket<*> -> {
                val children = packet.subPackets().toList()
                val closing = writer.lastSeq
                children.withIndex().count { (at, child) -> !dispatch.scheduled(child, closing - children.size + at) }
            }
            packet === decoded && kept -> if (dispatch.scheduled(packet, writer.lastSeq)) 0 else 1
            else -> 0
        }
        repeat(lost) { writer.lostNote() }
    }

    fun handling(packet: Any) {
        handling = if (packet is BundlePacket<*>) -1 else dispatch.handling(packet)
    }

    fun handled() {
        if (handling >= 0) writer.note(dispatch.note(handling))
        handling = -1
    }

    fun tick() = dispatch.tick()
}

object PacketArchive {
    /** @keep The connection's channel is set once it is active, which can be after the login starts, so it is read when a frame comes. */
    private class Session(val connection: Connection, writer: ArchiveWriter) {
        val archive = ArchiveSession(writer)
        val writer = writer

        fun owns(channel: Channel) = (connection as ConnectionChannelAccessor).`dragen$channel`() === channel
    }

    @Volatile
    private var on = true

    @Volatile
    private var session: Session? = null

    @Volatile
    private var problem: String? = null

    fun connecting(connection: Connection, listener: Any, address: String) {
        stop()
        if (!on) return
        problem = null
        val version = SharedConstants.getCurrentVersion()
        val now = System.currentTimeMillis()
        val header = ArchiveHeader(
            minecraft = version.name(),
            protocol = SharedConstants.getProtocolVersion(),
            dataVersion = version.dataVersion().version(),
            mod = FabricLoader.getInstance().getModContainer("dragen").map { it.metadata.version.friendlyString }.orElse("unknown"),
            server = (listener as? ClientHandshakePacketListenerImpl)?.let { (it as HandshakeServerAccessor).`dragen$serverData`()?.ip } ?: address,
            startedAt = now,
        )
        val folder = Minecraft.getInstance().gameDirectory.toPath().resolve("dragen/archives")
        val file = folder.resolve(Instant.ofEpochMilli(now).toString().replace(':', '-') + ARCHIVE_SUFFIX)
        session = Session(connection, ArchiveWriter(file, header, tell = ::tell))
    }

    private fun tell(message: String) {
        problem = message
        val client = Minecraft.getInstance()
        client.execute { client.gui.hud.chat.addClientSystemMessage(Component.literal("Packet archive: $message")) }
    }

    fun frame(channel: Channel, phase: ConnectionProtocol, bytes: ByteBuf): Boolean {
        val session = session ?: return false
        if (!session.owns(channel)) return false
        session.archive.frame(phase.id(), bytes)
        return true
    }

    fun decoded(packet: Any) {
        session?.archive?.decoded(packet)
    }

    fun scheduled(packet: Any) {
        session?.archive?.scheduled(packet)
    }

    fun handling(packet: Any) {
        session?.archive?.handling(packet)
    }

    fun handled() {
        session?.archive?.handled()
    }

    fun tick() {
        session?.archive?.tick()
    }

    fun disconnected(channel: Channel) {
        if (session?.owns(channel) == true) stop()
    }

    fun off(): ArchiveWriter? {
        on = false
        return stop()
    }

    fun on() {
        on = true
    }

    fun status(): String {
        val failed = problem?.let { " Last problem: $it" }.orEmpty()
        val writer = session?.writer
            ?: return (if (on) "No archive is open. One starts when you join a server." else "The packet archive is off until the game restarts.") + failed
        val size = if (writer.file.exists()) writer.file.fileSize() else 0L
        return "Archiving to ${writer.file}, ${size / 1024} KiB in this part so far.$failed"
    }

    private fun stop(): ArchiveWriter? {
        val writer = session?.writer ?: return null
        session = null
        writer.close()
        return writer
    }
}
