package io.github.noxaur.dragen.debug.mixin;

import io.github.noxaur.dragen.debug.archive.PacketArchive;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** @keep Past shouldHandleMessage, so a packet the game drops after a disconnect gets no tick. */
@Mixin(targets = "net.minecraft.network.PacketProcessor$ListenerAndPacket")
abstract class ArchiveHandledMixin {
    @Shadow
    @Final
    private Packet<?> packet;

    @Inject(method = "handle", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V"))
    private void dragen$handled(CallbackInfo ci) {
        PacketArchive.INSTANCE.handled(packet);
    }
}
