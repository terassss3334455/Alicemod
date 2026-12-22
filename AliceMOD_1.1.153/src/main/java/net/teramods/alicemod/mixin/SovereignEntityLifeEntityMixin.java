package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.sovereign.SovereignEntityLifeService;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Base Entity guards for AliceMOD's common life service and the Trial Blade's isolated life domain. */
@Mixin(value = Entity.class, priority = 1500)
public abstract class SovereignEntityLifeEntityMixin {
    @Inject(method = "isAlive()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$useCommonAliveState(CallbackInfoReturnable<Boolean> cir) {
        Entity self = (Entity)(Object)this;
        Boolean blade = SovereignBladeTrialService.readIndependentAlive(self);
        if (blade != null) { cir.setReturnValue(blade); return; }
        Boolean result = SovereignEntityLifeService.readAliveOverride(self);
        if (result != null) cir.setReturnValue(result);
    }

    @Inject(method = "remove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$routeEntityRemoval(RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity)(Object)this;
        if (SovereignBladeTrialService.blocksExternalRemoval(self)) {
            ci.cancel();
            return;
        }
        if (!SovereignBladeTrialService.isManagedBySword(self)) {
            SovereignEntityLifeService.onRemovalRequested(self, reason);
        }
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockBaseDamageWhileSwordManaged(DamageSource source, float amount,
                                                            CallbackInfoReturnable<Boolean> cir) {
        if (SovereignBladeTrialService.blocksExternalDamage((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "isPickable()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$disableSwordManagedPicking(CallbackInfoReturnable<Boolean> cir) {
        if (SovereignBladeTrialService.isManagedBySword((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "isPushable()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$disableSwordManagedPushing(CallbackInfoReturnable<Boolean> cir) {
        if (SovereignBladeTrialService.isManagedBySword((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "canBeCollidedWith()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$disableSwordManagedCollision(CallbackInfoReturnable<Boolean> cir) {
        if (SovereignBladeTrialService.isManagedBySword((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "isAttackable()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$disableSwordManagedAttackability(CallbackInfoReturnable<Boolean> cir) {
        if (SovereignBladeTrialService.isManagedBySword((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "getBoundingBox()Lnet/minecraft/world/phys/AABB;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$emptySwordManagedHitbox(CallbackInfoReturnable<AABB> cir) {
        Entity self = (Entity)(Object)this;
        if (!SovereignBladeTrialService.isManagedBySword(self)) return;
        Vec3 pos = self.position();
        cir.setReturnValue(new AABB(pos.x, pos.y, pos.z, pos.x, pos.y, pos.z));
    }
}
