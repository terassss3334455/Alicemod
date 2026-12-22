package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import net.teramods.alicemod.sovereign.NamelessPlayerErasureService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Per-identity ingress filters for direct foreign-JAR mutations of protected players and AliceMOD living actors. */
@Mixin(value = LivingEntity.class, priority = 2147483647)
public abstract class NamelessAegisForeignJarImpactMixin {
    @Unique
    private LivingEntity alicemod$foreignJarLivingEntitySelf() { return (LivingEntity)(Object)this; }
    @Unique
    private boolean alicemod$foreignJarBlocked(String operation) {
        return NamelessPlayerErasureService.shouldBlockExternalMutation(alicemod$foreignJarLivingEntitySelf())
                || NamelessAegisForeignJarGate.shouldBlockEntityMutation(alicemod$foreignJarLivingEntitySelf(), operation);
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignJarDamage(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$foreignJarBlocked("LivingEntity.hurt")) cir.setReturnValue(false);
    }

    @Inject(method = "die(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignJarDeath(DamageSource source, CallbackInfo ci) {
        if (alicemod$foreignJarBlocked("LivingEntity.die")) ci.cancel();
    }

    @Inject(method = "setHealth(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarHealth(float health, CallbackInfo ci) {
        if (alicemod$foreignJarBlocked("LivingEntity.setHealth")) ci.cancel();
    }

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarAddEffect(MobEffectInstance effect, Entity source,
                                                    CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$foreignJarBlocked("LivingEntity.addEffect")) cir.setReturnValue(false);
    }

    @Inject(method = "forceAddEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarForceEffect(MobEffectInstance effect, Entity source, CallbackInfo ci) {
        if (alicemod$foreignJarBlocked("LivingEntity.forceAddEffect")) ci.cancel();
    }

    @Inject(method = "removeEffect(Lnet/minecraft/world/effect/MobEffect;)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockForeignJarEffectRemoval(MobEffect effect, CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$foreignJarBlocked("LivingEntity.removeEffect")) cir.setReturnValue(false);
    }

    @Inject(method = "knockback(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarKnockback(double strength, double x, double z, CallbackInfo ci) {
        if (alicemod$foreignJarBlocked("LivingEntity.knockback")) ci.cancel();
    }
}
