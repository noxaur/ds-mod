package io.github.noxaur.dragen.debug.mixin;

import io.github.noxaur.dragen.debug.archive.PacketArchive;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.ClientboundPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.ProtocolInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** @keep Only a play connection starts an archive, so a server list ping does not, and singleplayer's in-memory channel decodes no frame. */
@Mixin(Connection.class)
abstract class ArchiveConnectionMixin {
    @Shadow
    public abstract boolean isMemoryConnection();

    @Inject(
        method = "initiateServerboundPlayConnection(Ljava/lang/String;ILnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/ClientboundPacketListener;Z)V",
        at = @At("HEAD")
    )
    private void dragen$start(String host, int port, ProtocolInfo<?> outbound, ProtocolInfo<?> inbound, ClientboundPacketListener listener, boolean transfer, CallbackInfo ci) {
        if (isMemoryConnection()) return;
        PacketArchive.INSTANCE.connecting((Connection) (Object) this, listener, host + ":" + port);
    }

    @Inject(method = "channelInactive", at = @At("HEAD"))
    private void dragen$end(ChannelHandlerContext context, CallbackInfo ci) {
        PacketArchive.INSTANCE.disconnected(context.channel());
    }
}
