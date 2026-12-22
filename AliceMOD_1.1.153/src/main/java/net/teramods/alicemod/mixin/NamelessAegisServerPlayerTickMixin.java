package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.damagesource.DamageSource;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.util.ITeleporter;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ServerPlayer.class, priority = 2147483647)
public abstract class NamelessAegisServerPlayerTickMixin {
    @Inject(method = "tick()V", at = @At("TAIL"), require = 0)
    private void alicemod$markAttunedServerPlayerTick(CallbackInfo ci) {
        NamelessAegisProtection.markPlayerTicked((ServerPlayer)(Object)this);
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$denyDamageAtServerPlayerOverride(DamageSource source, float amount,
                                                            CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.shouldBlockDamage((ServerPlayer)(Object)this, source)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignServerPlayerTeleport(ServerLevel destination, double x, double y, double z,
            Set<RelativeMovement> flags, float yaw, float pitch, CallbackInfoReturnable<Boolean> cir) {
        ServerPlayer player = (ServerPlayer)(Object)this;
        if (NamelessAegisForeignJarGate.shouldBlock(player, "ServerPlayer.teleportTo(flags)")) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDFF)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignServerPlayerTeleportLegacy(ServerLevel destination, double x, double y, double z,
            float yaw, float pitch, CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer)(Object)this;
        if (NamelessAegisForeignJarGate.shouldBlock(player, "ServerPlayer.teleportTo")) ci.cancel();
    }

    @Inject(method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraftforge/common/util/ITeleporter;)Lnet/minecraft/world/entity/Entity;",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void alicemod$beginAegisServerPlayerDimensionChange(ServerLevel destination, ITeleporter teleporter,
            CallbackInfoReturnable<Entity> cir) {
        ServerPlayer player = (ServerPlayer)(Object)this;
        // Forge 1.20.1's concrete ServerPlayer override is the ITeleporter overload.
        // The non-ITeleporter overload is inherited from Entity and is guarded there.
        if (NamelessAegisForeignJarGate.shouldBlock(player, "ServerPlayer.changeDimension(ITeleporter)")) {
            cir.setReturnValue(null);
            return;
        }
        NamelessAegisProtection.beginDimensionTransfer(player);
    }

    @Inject(method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraftforge/common/util/ITeleporter;)Lnet/minecraft/world/entity/Entity;",
            at = @At("RETURN"), require = 0, remap = false)
    private void alicemod$endAegisServerPlayerDimensionChange(ServerLevel destination, ITeleporter teleporter,
            CallbackInfoReturnable<Entity> cir) {
        NamelessAegisProtection.endDimensionTransfer((ServerPlayer)(Object)this);
    }
}
