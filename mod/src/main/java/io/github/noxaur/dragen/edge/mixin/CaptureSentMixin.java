package io.github.noxaur.dragen.edge.mixin;

import io.github.noxaur.dragen.edge.capture.Recorder;
import io.github.noxaur.dragen.edge.input.InputApproved;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@InputApproved(by = "noxaur", hash = "08fdb80eaac8")
@Mixin(ClientCommonPacketListenerImpl.class)
abstract class CaptureSentMixin {
    @Inject(method = "send", at = @At("HEAD"))
    private void dragen$sent(Packet<?> packet, CallbackInfo ci) {
        Recorder.INSTANCE.onSent(packet);
    }
}
