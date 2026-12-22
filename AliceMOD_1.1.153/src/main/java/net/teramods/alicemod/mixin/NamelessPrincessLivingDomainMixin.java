package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
public abstract class NamelessPrincessLivingDomainMixin {
    private boolean alicemod$domainLocked() {
        LivingEntity self = (LivingEntity)(Object)this;
        return !(self instanceof net.minecraft.world.entity.player.Player)
                && NamelessPrincessDomain.contains(self) && !SovereignPriorityController.isFinalizing(self)
                && !SovereignPriorityController.isOwnedAbilityAttack(self);
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyForeignDamageInsideDomain(DamageSource source, float amount,
                                                         CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$domainLocked()) cir.setReturnValue(false);
    }

    @Inject(method = "heal(F)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyForeignHealingInsideDomain(float amount, CallbackInfo ci) {
        if (alicemod$domainLocked()) ci.cancel();
    }

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;)Z", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyEffectInsideDomain(MobEffectInstance effect, CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$domainLocked()) cir.setReturnValue(false);
    }

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), cancellable = true)
    private void alicemod$denySourcedEffectInsideDomain(MobEffectInstance effect, Entity source,
                                                         CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$domainLocked()) cir.setReturnValue(false);
    }

    @Inject(method = "forceAddEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyForcedEffectInsideDomain(MobEffectInstance effect, Entity source, CallbackInfo ci) {
        if (alicemod$domainLocked()) ci.cancel();
    }



    @Inject(method = "isAlive()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$maskExternalDeadState(CallbackInfoReturnable<Boolean> cir) {
        // Non-player targets are held in a sovereign terminal state until our own erasure
        // scope runs. Players retain vanilla dead/alive semantics so their death screen,
        // removal bookkeeping and respawn pipeline cannot be trapped by the domain lock.
        if (alicemod$domainLocked() && !((Object)this instanceof net.minecraft.world.entity.player.Player))
            cir.setReturnValue(true);
    }

    @Inject(method = "isDeadOrDying()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$maskExternalDyingState(CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$domainLocked() && !((Object)this instanceof net.minecraft.world.entity.player.Player))
            cir.setReturnValue(false);
    }

    @Inject(method = "tickDeath()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$stopExternalDeathTicker(CallbackInfo ci) {
        if (alicemod$domainLocked() && !((Object)this instanceof net.minecraft.world.entity.player.Player)) ci.cancel();
    }

    @Inject(method = "setHealth(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyExternalDirectHealthWrite(float health, CallbackInfo ci) {
        if (alicemod$domainLocked()) ci.cancel();
    }

    @Inject(method = "die(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyExternalDeathTransition(DamageSource source, CallbackInfo ci) {
        if (alicemod$domainLocked()) ci.cancel();
    }

    @Inject(method = "tickEffects()V", at = @At("HEAD"), cancellable = true)
    private void alicemod$stopExistingEffectProcessingInsideDomain(CallbackInfo ci) {
        if (alicemod$domainLocked()) {
            // Pause foreign effect ticking without deleting effects already applied to the entity.
            ci.cancel();
        }
    }
}
