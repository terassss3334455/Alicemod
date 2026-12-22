package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Exact-target anti-recovery guard during an AliceMOD-owned terminal attack. */
@Mixin(value = LivingEntity.class, priority = 2147483647)
public abstract class SovereignUniversalDefenseMixin {
    @Unique
    private LivingEntity alicemod$sovereignDefenseSelf() { return (LivingEntity)(Object)this; }

    @Unique
    private boolean alicemod$isTerminalTarget() {
        LivingEntity self = alicemod$sovereignDefenseSelf();
        return !(self instanceof Player) && !NamelessAegisProtection.isDeathProtected(self)
                && (SovereignPriorityController.isOwnedAbilityAttack(self)
                || SovereignPriorityController.isFinalizing(self)
                || SovereignPriorityController.isOwnedCombatAttack(self));
    }

    @Inject(method = "setHealth(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyForeignHealthRestore(float health, CallbackInfo ci) {
        if (alicemod$isTerminalTarget() && Float.isFinite(health) && health > 0.0F) ci.cancel();
    }

    @Inject(method = "heal(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyForeignHealing(float amount, CallbackInfo ci) {
        if (alicemod$isTerminalTarget() && amount > 0.0F) ci.cancel();
    }

    @Inject(method = "setAbsorptionAmount(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyForeignAbsorption(float amount, CallbackInfo ci) {
        if (alicemod$isTerminalTarget() && amount > 0.0F) ci.cancel();
    }
}
