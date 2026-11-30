package io.github.noxaur.dragen.debug.archive

import io.netty.buffer.ByteBuf
import io.github.noxaur.dragen.debug.mixin.ConnectionChannelAccessor
import io.github.noxaur.dragen.debug.mixin.HandshakeServerAccessor
import io.netty.channel.Channel
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.SharedConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl
import net.minecraft.network.Connection
import net.minecraft.network.ConnectionProtocol
import net.minecraft.network.protocol.BundlePacket
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.exists
import kotlin.io.path.fileSize

object PacketArchive {
    /** @keep The connection's channel is set once it is active, which can be after the login starts, so it is read when a frame comes. */
    private class Session(val connection: Connection, val writer: ArchiveWriter) {
        val dispatch = Dispatch()

        fun owns(channel: Channel) = (connection as ConnectionChannelAccessor).`dragen$channel`() === channel
    }

    @Volatile
    private var on = true

    @Volatile
    private var session: Session? = null

    fun connecting(connection: Connection, listener: Any, address: String) {
        stop()
        if (!on) return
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
        session = Session(connection, ArchiveWriter(file, header))
    }

    fun frame(channel: Channel, phase: ConnectionProtocol, bytes: ByteBuf): Int {
        val session = session ?: return -1
        if (!session.owns(channel)) return -1
        val copy = ByteArray(bytes.readableBytes())
        bytes.getBytes(bytes.readerIndex(), copy)
        return session.writer.frame(phase.id(), copy)
    }

    fun decoded(seq: Int, packet: Any) {
        session?.dispatch?.decoded(seq, packet)
    }

    fun handled(packet: Any) {
        val session = session ?: return
        if (packet is BundlePacket<*>) return
        session.dispatch.handled(packet)?.let(session.writer::note)
    }

    fun tick() {
        session?.dispatch?.tick()
    }

    fun disconnected(channel: Channel) {
        if (session?.owns(channel) == true) stop()
    }

    fun off(): Path? {
        on = false
        return stop()
    }

    fun on() {
        on = true
    }

    fun status(): String {
        val writer = session?.writer ?: return if (on) "No archive is open. One starts when you join a server." else "The packet archive is off until the game restarts."
        val size = if (writer.file.exists()) writer.file.fileSize() else 0L
        val failed = writer.failure?.let { " It stopped writing: $it" }.orEmpty()
        return "Archiving to ${writer.file}, ${size / 1024} KiB so far.$failed"
    }

    private fun stop(): Path? {
        val writer = session?.writer ?: return null
        session = null
        writer.close()
        return writer.file
    }
}
