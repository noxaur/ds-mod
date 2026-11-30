package io.github.noxaur.dragen.debug.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.noxaur.dragen.debug.archive.PacketArchive;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** @keep A bundle's children are handled in order inside the bundle's own handling, so each gets its own note here. */
@Mixin(ClientPacketListener.class)
abstract class ArchiveBundleMixin {
    @WrapOperation(method = "handleBundlePacket", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V"))
    private void dragen$child(Packet<?> child, PacketListener listener, Operation<Void> original) {
        PacketArchive.INSTANCE.handling(child);
        PacketArchive.INSTANCE.handled();
        original.call(child, listener);
    }
}
