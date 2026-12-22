package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** LivingEntity boundary for the attuned chestplate session: incoming foreign damage and targeting are denied. */
@Mixin(value = LivingEntity.class, priority = 2147483647)
public abstract class NamelessAegisNonEntityLivingMixin {
    @Unique
    private boolean alicemod$isProjectedAegisPlayer() {
        LivingEntity self = (LivingEntity)(Object)this;
        return self instanceof Player player && NamelessAegisProtection.isSessionProtected(player);
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$rejectAllEntityDamageWhileProjected(DamageSource source, float amount,
                                                               CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (NamelessAegisProtection.shouldBlockDamage(self, source)) cir.setReturnValue(false);
    }

    @Inject(method = "actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$rejectDirectDamageApplication(DamageSource source, float amount, CallbackInfo ci) {
        if (NamelessAegisProtection.shouldBlockDamage((Entity)(Object)this, source)) ci.cancel();
    }

    @Inject(method = "setHealth(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$rejectDirectHealthReduction(float health, CallbackInfo ci) {
        if (NamelessAegisProtection.shouldBlockHealthDecrease((Entity)(Object)this, health)) ci.cancel();
    }

    @Inject(method = "canBeSeenAsEnemy()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$hideFromHostileAi(CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isProjectedAegisPlayer()
                && NamelessAegisForeignJarGate.shouldBlock((Player)(Object)this, "LivingEntity.canBeSeenAsEnemy")) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "canBeAffected(Lnet/minecraft/world/effect/MobEffectInstance;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$detachFromEffectTargeting(net.minecraft.world.effect.MobEffectInstance effect,
                                                     CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isProjectedAegisPlayer()
                && NamelessAegisForeignJarGate.shouldBlock((Player)(Object)this, "LivingEntity.canBeAffected")) {
            cir.setReturnValue(false);
        }
    }
}
