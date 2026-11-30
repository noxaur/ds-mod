package io.github.noxaur.dragen.debug.mixin;

import io.github.noxaur.dragen.debug.archive.PacketArchive;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import net.minecraft.network.PacketDecoder;
import net.minecraft.network.ProtocolInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** @keep The frame arrives here decrypted and decompressed, before the codec reads its packet id, so a frame that fails to decode is kept too. */
@Mixin(PacketDecoder.class)
abstract class ArchiveFramesMixin {
    @Shadow
    @Final
    private ProtocolInfo<?> protocolInfo;

    @Unique
    private int dragen$seq = -1;

    @Inject(method = "decode", at = @At("HEAD"))
    private void dragen$copy(ChannelHandlerContext context, ByteBuf in, List<Object> out, CallbackInfo ci) {
        dragen$seq = PacketArchive.INSTANCE.frame(context.channel(), protocolInfo.id(), in);
    }

    @Inject(method = "decode", at = @At("RETURN"))
    private void dragen$decoded(ChannelHandlerContext context, ByteBuf in, List<Object> out, CallbackInfo ci) {
        if (dragen$seq < 0) return;
        PacketArchive.INSTANCE.decoded(dragen$seq, out.get(out.size() - 1));
        dragen$seq = -1;
    }
}
