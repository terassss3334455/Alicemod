package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.teramods.alicemod.sovereign.SovereignEntityLifeService;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** LivingEntity hooks: the Trial Blade's private HP/life source wins before the common service. */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class SovereignEntityLifeLivingMixin {
    @Inject(method = "getMaxHealth()F", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$readAuthoritativeMaximumHealth(CallbackInfoReturnable<Float> cir) {
        LivingEntity self = (LivingEntity)(Object)this;
        Float blade = SovereignBladeTrialService.readIndependentMaxHealth(self);
        if (blade != null) { cir.setReturnValue(blade); return; }
        Float maximum = SovereignEntityLifeService.readMaxHealthOverride(self);
        if (maximum != null) cir.setReturnValue(maximum);
    }

    @Inject(method = "getHealth()F", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$readAuthoritativeHealth(CallbackInfoReturnable<Float> cir) {
        LivingEntity self = (LivingEntity)(Object)this;
        Float blade = SovereignBladeTrialService.readIndependentHealth(self);
        if (blade != null) { cir.setReturnValue(blade); return; }
        Float health = SovereignEntityLifeService.readHealthOverride(self);
        if (health != null) cir.setReturnValue(health);
    }

    @Inject(method = "setHealth(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$writeAuthoritativeHealth(float health, CallbackInfo ci) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (SovereignBladeTrialService.writeIndependentHealth(self, health)) { ci.cancel(); return; }
        if (SovereignEntityLifeService.writeHealthOverride(self, health)) ci.cancel();
    }

    @Inject(method = "isDeadOrDying()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$readAuthoritativeDeathState(CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity)(Object)this;
        Boolean blade = SovereignBladeTrialService.readIndependentDeadOrDying(self);
        if (blade != null) { cir.setReturnValue(blade); return; }
        Boolean result = SovereignEntityLifeService.readDeadOrDyingOverride(self);
        if (result != null) cir.setReturnValue(result);
    }

    @Inject(method = "isAlive()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$readAuthoritativeLivingState(CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity)(Object)this;
        Boolean blade = SovereignBladeTrialService.readIndependentAlive(self);
        if (blade != null) { cir.setReturnValue(blade); return; }
        Boolean result = SovereignEntityLifeService.readAliveOverride(self);
        if (result != null) cir.setReturnValue(result);
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockLivingDamageWhileSwordManaged(DamageSource source, float amount,
                                                             CallbackInfoReturnable<Boolean> cir) {
        if (SovereignBladeTrialService.blocksExternalDamage((LivingEntity)(Object)this)) cir.setReturnValue(false);
    }

    /** A direct foreign die() call cannot bypass the blade-owned lifecycle. */
    @Inject(method = "die(Lnet/minecraft/world/damagesource/DamageSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$routeLivingDeath(DamageSource source, CallbackInfo ci) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (SovereignBladeTrialService.isManagedBySword(self)) {
            ci.cancel();
            return;
        }
        SovereignEntityLifeService.onDie(self, source);
    }
}
