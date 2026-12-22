package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = PlayerList.class, priority = 2000)
public abstract class NamelessAegisPlayerListLifecycleMixin {
    @Inject(method = "remove(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"), require = 0)
    private void alicemod$beginAegisLogout(ServerPlayer player, CallbackInfo ci) {
        NamelessAegisProtection.beginPlayerListLifecycle(player);
    }

    @Inject(method = "remove(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("RETURN"), require = 0)
    private void alicemod$endAegisLogout(ServerPlayer player, CallbackInfo ci) {
        NamelessAegisProtection.endPlayerListLifecycle(player);
    }

    @Inject(method = "respawn(Lnet/minecraft/server/level/ServerPlayer;Z)Lnet/minecraft/server/level/ServerPlayer;",
            at = @At("HEAD"), require = 0)
    private void alicemod$beginAegisRespawn(ServerPlayer player, boolean alive,
                                             CallbackInfoReturnable<ServerPlayer> cir) {
        NamelessAegisProtection.beginPlayerListLifecycle(player);
    }

    @Inject(method = "respawn(Lnet/minecraft/server/level/ServerPlayer;Z)Lnet/minecraft/server/level/ServerPlayer;",
            at = @At("RETURN"), require = 0)
    private void alicemod$endAegisRespawn(ServerPlayer player, boolean alive,
                                           CallbackInfoReturnable<ServerPlayer> cir) {
        NamelessAegisProtection.endPlayerListLifecycle(player);
    }
}
