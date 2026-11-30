package io.github.noxaur.dragen.debug.mixin;

import io.github.noxaur.dragen.debug.archive.PacketArchive;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** @keep The Netty thread schedules a packet right after decoding its frame, in the same read, and a bundle once its closing frame is decoded. The
 * link is published after the closed check and before the packet enters the queue the client reads, so the client never handles a packet whose link
 * is not there yet. */
@Mixin(PacketProcessor.class)
abstract class ArchiveScheduledMixin {
    @Inject(method = "scheduleIfPossible", at = @At(value = "INVOKE", target = "Ljava/util/Queue;add(Ljava/lang/Object;)Z"))
    private void dragen$scheduled(PacketListener listener, Packet<?> packet, CallbackInfo ci) {
        PacketArchive.INSTANCE.scheduled(packet);
    }
}
