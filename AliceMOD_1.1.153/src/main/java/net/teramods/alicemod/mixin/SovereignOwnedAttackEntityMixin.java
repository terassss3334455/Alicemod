package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Adds AliceMOD's explicit attack scope to the vanilla invulnerability gate. */
@Mixin(value = Entity.class, priority = 2147483647)
public abstract class SovereignOwnedAttackEntityMixin {
    @Inject(method = "isInvulnerableTo", at = @At("HEAD"), cancellable = true)
    private void alicemod$ownedAttackIgnoresInvulnerability(DamageSource source,
                                                             CallbackInfoReturnable<Boolean> cir) {
        Entity self = (Entity) (Object) this;
        if (SovereignPriorityController.isOwnedCombatAttack(self)
                && !NamelessAegisProtection.isDeathProtected(self)) {
            cir.setReturnValue(false);
        }
    }

    /** Prevent another callback from restoring vanilla invulnerability inside the owned-hit window. */
    @Inject(method = "setInvulnerable(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$keepTargetVulnerable(boolean invulnerable,
                                               org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        Entity self = (Entity)(Object)this;
        if (invulnerable && SovereignPriorityController.isOwnedCombatAttack(self)
                && !NamelessAegisProtection.isDeathProtected(self)) ci.cancel();
    }

}
