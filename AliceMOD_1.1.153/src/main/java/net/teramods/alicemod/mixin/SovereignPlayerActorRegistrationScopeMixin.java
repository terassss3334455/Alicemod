package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.SovereignPlayerActorService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Allows only vanilla login, respawn and dimension-transfer funnels to reattach a Player shell. */
@Mixin(value = ServerLevel.class, priority = 1200)
public abstract class SovereignPlayerActorRegistrationScopeMixin {
    @Inject(method = "addNewPlayer(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"), require = 0)
    private void alicemod$allowLoginRegistrationBegin(ServerPlayer player, CallbackInfo ci) {
        SovereignPlayerActorService.beginWorldRegistration(player);
    }

    @Inject(method = "addNewPlayer(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("RETURN"), require = 0)
    private void alicemod$allowLoginRegistrationEnd(ServerPlayer player, CallbackInfo ci) {
        SovereignPlayerActorService.endWorldRegistration(player);
    }

    @Inject(method = "addRespawnedPlayer(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"), require = 0)
    private void alicemod$allowRespawnRegistrationBegin(ServerPlayer player, CallbackInfo ci) {
        SovereignPlayerActorService.beginWorldRegistration(player);
    }

    @Inject(method = "addRespawnedPlayer(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("RETURN"), require = 0)
    private void alicemod$allowRespawnRegistrationEnd(ServerPlayer player, CallbackInfo ci) {
        SovereignPlayerActorService.endWorldRegistration(player);
    }

    @Inject(method = "addDuringTeleport(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), require = 0)
    private void alicemod$allowTeleportRegistrationBegin(Entity entity, CallbackInfo ci) {
        if (entity instanceof ServerPlayer player) SovereignPlayerActorService.beginWorldRegistration(player);
    }

    @Inject(method = "addDuringTeleport(Lnet/minecraft/world/entity/Entity;)V", at = @At("RETURN"), require = 0)
    private void alicemod$allowTeleportRegistrationEnd(Entity entity, CallbackInfo ci) {
        if (entity instanceof ServerPlayer player) SovereignPlayerActorService.endWorldRegistration(player);
    }

    @Inject(method = "addDuringCommandTeleport(Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At("HEAD"), require = 0)
    private void alicemod$allowCommandTeleportBegin(ServerPlayer player, CallbackInfo ci) {
        SovereignPlayerActorService.beginWorldRegistration(player);
    }

    @Inject(method = "addDuringCommandTeleport(Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At("RETURN"), require = 0)
    private void alicemod$allowCommandTeleportEnd(ServerPlayer player, CallbackInfo ci) {
        SovereignPlayerActorService.endWorldRegistration(player);
    }

    @Inject(method = "addDuringPortalTeleport(Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At("HEAD"), require = 0)
    private void alicemod$allowPortalTeleportBegin(ServerPlayer player, CallbackInfo ci) {
        SovereignPlayerActorService.beginWorldRegistration(player);
    }

    @Inject(method = "addDuringPortalTeleport(Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At("RETURN"), require = 0)
    private void alicemod$allowPortalTeleportEnd(ServerPlayer player, CallbackInfo ci) {
        SovereignPlayerActorService.endWorldRegistration(player);
    }
}
