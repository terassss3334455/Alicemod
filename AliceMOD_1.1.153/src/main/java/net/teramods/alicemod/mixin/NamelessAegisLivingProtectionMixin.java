package net.teramods.alicemod.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LivingEntity.class, priority = -100)
public abstract class NamelessAegisLivingProtectionMixin {
    @Shadow @Final private static EntityDataAccessor<Float> DATA_HEALTH_ID;
    @Shadow protected boolean dead;
    @Shadow int deathTime;

    @Inject(method = "defineSynchedData()V", at = @At("RETURN"), require = 0)
    private void alicemod$captureAegisHealthKey(CallbackInfo ci) {
        NamelessAegisProtection.registerHealthAccessor(DATA_HEALTH_ID);
    }

    @Inject(method = "tick()V", at = @At("TAIL"), require = 0)
    private void alicemod$repairAegisLivingState(CallbackInfo ci) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (NamelessAegisProtection.isDeathProtected(self)) {
            if (!Float.isFinite(self.getHealth()) || self.getHealth() <= 0.0F) self.setHealth(1.0F);
            this.dead = false;
            this.deathTime = 0;
        }
        if (NamelessAegisProtection.isSessionProtected(self)) {
            if (self.getTicksFrozen() > 0) self.setTicksFrozen(0);
            if (self.getPose() == Pose.DYING) self.setPose(Pose.STANDING);
        }
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$denyForeignDamageToAttunedWearer(DamageSource source, float amount,
                                                            CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.shouldBlockDamage((Entity)(Object)this, source)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$denyDirectDamageApplication(DamageSource source, float amount, CallbackInfo ci) {
        if (NamelessAegisProtection.shouldBlockDamage((Entity)(Object)this, source)) ci.cancel();
    }

    @Inject(method = "setHealth(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyAegisHealthReduction(float health, CallbackInfo ci) {
        if (NamelessAegisProtection.shouldBlockHealthDecrease((Entity)(Object)this, health)) ci.cancel();
    }

    @Inject(method = "knockback(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyForeignKnockback(double strength, double x, double z, CallbackInfo ci) {
        if ((Object)this instanceof Player player && NamelessAegisForeignJarGate.shouldBlock(
                player, "LivingEntity.knockback")) ci.cancel();
    }

    @Inject(method = "tickDeath()V", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisDeathTick(CallbackInfo ci) {
        if (!NamelessAegisProtection.isDeathProtected((Entity)(Object)this)) return;
        LivingEntity self = (LivingEntity)(Object)this;
        if (!Float.isFinite(self.getHealth()) || self.getHealth() <= 0.0F) self.setHealth(1.0F);
        this.dead = false;
        this.deathTime = 0;
        ci.cancel();
    }

    @Inject(method = "isDeadOrDying()Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$maskAegisDeadState(CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.isDeathProtected((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "isImmobile()Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisImmobile(CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.isSessionProtected((Entity)(Object)this)) cir.setReturnValue(false);
    }

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), cancellable = true)
    private void alicemod$denyAegisHarmfulEffect(MobEffectInstance effect, Entity source,
                                                CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (NamelessAegisProtection.shouldBlockEffect(self, effect, source)) cir.setReturnValue(false);
    }

    @Inject(method = "forceAddEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyAegisForcedHarmfulEffect(MobEffectInstance effect, Entity source, CallbackInfo ci) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (NamelessAegisProtection.shouldBlockEffect(self, effect, source)) ci.cancel();
    }
}
