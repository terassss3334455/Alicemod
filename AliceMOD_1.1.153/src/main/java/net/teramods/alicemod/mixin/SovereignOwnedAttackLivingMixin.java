package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Exact-target penetration for AliceMOD's own attack/erasure scope. */
@Mixin(value = LivingEntity.class, priority = 2147483647)
public abstract class SovereignOwnedAttackLivingMixin {
    /**
     * Highest-priority exact-target bypass for early hurt gates from unrelated event handlers.
     * This only acknowledges AliceMOD's own finalization request; force-health-zero and the
     * exact manager/removal verifier still decide whether erasure actually completed.
     */
    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$acceptOwnTerminalHitBeforeForeignGate(DamageSource source, float amount,
                                                                 CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (SovereignPriorityController.isFinalizing(self)
                && !(self instanceof net.minecraft.world.entity.player.Player)
                && !NamelessAegisProtection.isDeathProtected(self)) {
            cir.setReturnValue(true);
        }
    }

    /** Prevent death-trigger listeners from creating independent corpses/respawn artifacts for a target
     * while the sovereign final-state operation is active. The owning erasure service removes it
     * through its exact-object manager and world-removal path immediately afterwards. */
    @Inject(method = "die", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$suppressForeignDeathTriggerForFinalization(DamageSource source, CallbackInfo ci) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (SovereignPriorityController.isFinalizing(self)
                && !(self instanceof net.minecraft.world.entity.player.Player)
                && !NamelessAegisProtection.isDeathProtected(self)) ci.cancel();
    }
    @Inject(method = "hurt", at = @At("HEAD"))
    private void alicemod$resetDamageCooldownForOwnedAttack(DamageSource source, float amount,
                                                            CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SovereignPriorityController.isOwnedCombatAttack(self)
                || NamelessAegisProtection.isDeathProtected(self)) return;
        self.invulnerableTime = 0;
        try { self.setAbsorptionAmount(0.0F); } catch (Throwable ignored) { }
    }

    /** Shields are a vanilla defense stage too; bypass it only for the active exact-target attack. */
    @Inject(method = "isDamageSourceBlocked", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$penetrateShield(DamageSource source, CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (SovereignPriorityController.isOwnedCombatAttack(self)
                && !NamelessAegisProtection.isDeathProtected(self)) cir.setReturnValue(false);
    }

    @Inject(method = "getDamageAfterArmorAbsorb", at = @At("HEAD"), cancellable = true)
    private void alicemod$penetrateArmor(DamageSource source, float amount,
                                         CallbackInfoReturnable<Float> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (SovereignPriorityController.isOwnedCombatAttack(self)
                && !NamelessAegisProtection.isDeathProtected(self)) cir.setReturnValue(amount);
    }

    @Inject(method = "getDamageAfterMagicAbsorb", at = @At("HEAD"), cancellable = true)
    private void alicemod$penetrateMagicAndEnchantments(DamageSource source, float amount,
                                                         CallbackInfoReturnable<Float> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (SovereignPriorityController.isOwnedCombatAttack(self)
                && !NamelessAegisProtection.isDeathProtected(self)) cir.setReturnValue(amount);
    }
}
