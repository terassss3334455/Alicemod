package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.RelativeMovement;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.Set;

/** Generic ServerGamePacketListener teleport ingress guard; no third-party class names are used. */
@Mixin(value = ServerGamePacketListenerImpl.class, priority = 2147483647)
public abstract class NamelessAegisServerTeleportIngressMixin {
    @Shadow @Final public ServerPlayer player;

    @Inject(method = "teleport(DDDFF)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$rejectForeignTeleport(double x, double y, double z, float yaw, float pitch,
                                                 CallbackInfo ci) {
        if (player != null && NamelessAegisForeignJarGate.shouldBlock(player, "ServerGamePacketListenerImpl.teleport")) {
            ci.cancel();
        }
    }

    @Inject(method = "teleport(DDDFFLjava/util/Set;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$rejectForeignTeleportWithFlags(double x, double y, double z, float yaw, float pitch,
                                                          Set<RelativeMovement> flags, CallbackInfo ci) {
        if (player != null && NamelessAegisForeignJarGate.shouldBlock(player, "ServerGamePacketListenerImpl.teleport(flags)")) {
            ci.cancel();
        }
    }
}
