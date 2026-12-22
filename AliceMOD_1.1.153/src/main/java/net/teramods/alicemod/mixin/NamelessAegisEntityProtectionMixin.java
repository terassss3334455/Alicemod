package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.SovereignCrossModDiagnostics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Entity.class, priority = 2147483647)
public abstract class NamelessAegisEntityProtectionMixin {
    @Inject(method = "tick()V", at = @At("TAIL"), require = 0)
    private void alicemod$recordAegisTick(CallbackInfo ci) {
        if ((Object)this instanceof Player player) NamelessAegisProtection.markPlayerTicked(player);
    }

    @Inject(method = "canUpdate()Z", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void alicemod$keepAegisPlayerUpdatable(CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) {
            SovereignCrossModDiagnostics.trace("AEGIS_SESSION_GATE", (Entity)(Object)this, "CAN_UPDATE_FORCED_TRUE",
                    "mixin=NamelessAegisEntityProtectionMixin method=Entity.canUpdate");
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "setRemoved(Lnet/minecraft/world/entity/Entity$RemovalReason;)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$guardAegisSetRemoved(Entity.RemovalReason reason, CallbackInfo ci) {
        if (NamelessAegisProtection.shouldBlockEntityRemovalCall((Entity)(Object)this, reason)) {
            SovereignCrossModDiagnostics.trace("AEGIS_REMOVAL_GATE", (Entity)(Object)this, "SET_REMOVED_BLOCKED",
                    "mixin=NamelessAegisEntityProtectionMixin method=Entity.setRemoved reason=" + reason);
            ci.cancel();
        }
    }

    @Inject(method = "isRemoved()Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$maskAegisRemovedState(CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.shouldHideRemovedState((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "isAlive()Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$preserveAegisAliveState(CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.isDeathProtected((Entity)(Object)this)) cir.setReturnValue(true);
    }

    @Inject(method = "isInvulnerableTo(Lnet/minecraft/world/damagesource/DamageSource;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$makeAttunedAegisWearerInvulnerable(DamageSource source,
                                                              CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.isSessionProtected((Entity)(Object)this)
                && NamelessAegisProtection.shouldBlockDamage((Entity)(Object)this, source)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "setTicksFrozen(I)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisFreeze(int ticks, CallbackInfo ci) {
        if (ticks > 0 && NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) ci.cancel();
    }

    @Inject(method = "getTicksFrozen()I", at = @At("HEAD"), cancellable = true)
    private void alicemod$maskAegisFreeze(CallbackInfoReturnable<Integer> cir) {
        if (NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) cir.setReturnValue(0);
    }

    @Inject(method = "isFullyFrozen()Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$maskAegisFullyFrozen(CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "isFreezing()Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$maskAegisFreezing(CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "getPercentFrozen()F", at = @At("HEAD"), cancellable = true)
    private void alicemod$maskAegisFrozenPercent(CallbackInfoReturnable<Float> cir) {
        if (NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) cir.setReturnValue(0.0F);
    }

    @Inject(method = "canFreeze()Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisFreezeCheck(CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "setPose(Lnet/minecraft/world/entity/Pose;)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisDyingPose(Pose pose, CallbackInfo ci) {
        if (pose == Pose.DYING && NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) ci.cancel();
    }

    @Inject(method = "setPos(DDD)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisVoidPosition(double x, double y, double z, CallbackInfo ci) {
        if (!NamelessAegisProtection.isSanePosition((Entity)(Object)this, x, y, z)) {
            SovereignCrossModDiagnostics.trace("AEGIS_POSITION_GATE", (Entity)(Object)this, "UNSAFE_POSITION_BLOCKED",
                    "mixin=NamelessAegisEntityProtectionMixin method=Entity.setPos requested=" + x + "," + y + "," + z);
            ci.cancel();
        }
    }

    @Inject(method = "setPosRaw(DDD)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisRawVoidPosition(double x, double y, double z, CallbackInfo ci) {
        if (!NamelessAegisProtection.isSanePosition((Entity)(Object)this, x, y, z)) {
            SovereignCrossModDiagnostics.trace("AEGIS_POSITION_GATE", (Entity)(Object)this, "UNSAFE_RAW_POSITION_BLOCKED",
                    "mixin=NamelessAegisEntityProtectionMixin method=Entity.setPosRaw requested=" + x + "," + y + "," + z);
            ci.cancel();
        }
    }

    @Inject(method = "setPos(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisVectorVoidPosition(Vec3 position, CallbackInfo ci) {
        if (position != null && !NamelessAegisProtection.isSanePosition((Entity)(Object)this,
                position.x, position.y, position.z)) {
            SovereignCrossModDiagnostics.trace("AEGIS_POSITION_GATE", (Entity)(Object)this, "UNSAFE_VECTOR_POSITION_BLOCKED",
                    "mixin=NamelessAegisEntityProtectionMixin method=Entity.setPos(Vec3) requested=" + position);
            ci.cancel();
        }
    }
}
