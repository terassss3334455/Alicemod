package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import net.teramods.alicemod.sovereign.SovereignErasureService;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import net.teramods.alicemod.util.PrincessCombat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Prevents third-party removal paths from erasing the Princess and her in-flight attack carriers. */
@Mixin(Entity.class)
public abstract class NamelessPrincessDirectRemovedMixin {
    @Inject(method = "isRemoved()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$maskExternalRemovalState(CallbackInfoReturnable<Boolean> cir) {
        Entity self = (Entity)(Object)this;
        if (SovereignBladeTrialService.isInternalRemovalAuthorized(self)) return;
        // Client removal packets must still dispose the local visual copy. The server copy
        // of a Princess projectile, however, must not be marked removed by a third-party
        // kill/discard call before its collision code gets a chance to run.
        if (!self.level().isClientSide
                && self instanceof net.teramods.alicemod.util.PrincessProjectileEntity projectile
                && !projectile.isOwnRemovalAuthorized()) {
            Entity.RemovalReason reason = self.getRemovalReason();
            if (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED) {
                cir.setReturnValue(false);
                return;
            }
        }
        // ServerPlayer uses isRemoved during dimension change, disconnect and respawn.
        // Its KILLED/DISCARDED exits are guarded separately below and by remove().
        if (!(self instanceof net.minecraft.world.entity.player.Player)
                && !PrincessCombat.isProtectedFaction(self)
                && NamelessPrincessDomain.contains(self) && !SovereignPriorityController.isFinalizing(self)
                && !SovereignPriorityController.isOwnedAbilityAttack(self)
                && !SovereignErasureService.isAuthorizedForRemoval(self)) {
            Entity.RemovalReason reason = self.getRemovalReason();
            if (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)
                cir.setReturnValue(false);
        }
    }

    @Inject(method = "remove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$protectPrincessProjectileFromForeignRemove(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity)(Object)this;
        if (SovereignBladeTrialService.isInternalRemovalAuthorized(self)) return;
        if (!self.level().isClientSide
                && self instanceof net.teramods.alicemod.util.PrincessProjectileEntity projectile
                && (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)
                && !projectile.isOwnRemovalAuthorized()) ci.cancel();
    }

    @Inject(method = "setRemoved(Lnet/minecraft/world/entity/Entity$RemovalReason;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyExternalDirectSetRemoved(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity)(Object)this;
        if (SovereignBladeTrialService.isInternalRemovalAuthorized(self)) return;
        if (!self.level().isClientSide
                && self instanceof net.teramods.alicemod.util.PrincessProjectileEntity projectile
                && (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)
                && !projectile.isOwnRemovalAuthorized()) {
            ci.cancel();
            return;
        }
        if (reason != null && (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)
                && !PrincessCombat.isProtectedFaction(self)
                && NamelessPrincessDomain.contains(self) && !SovereignPriorityController.isFinalizing(self)
                && !SovereignPriorityController.isOwnedAbilityAttack(self)
                && !SovereignErasureService.isAuthorizedForRemoval(self)) {
            ci.cancel();
        }
    }
}
