package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import net.teramods.alicemod.sovereign.SovereignErasureService;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class NamelessPrincessDomainRemovalMixin {
    @Inject(method = "remove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$denyForeignRemovalInsideDomain(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity)(Object)this;
        if ((reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)
                && (SovereignErasureService.isAuthorizedForRemoval(self)
                || SovereignBladeTrialService.isInternalRemovalAuthorized(self))) return;
        if (NamelessPrincessDomain.shouldBlockRemoval(self, reason)) ci.cancel();
    }
}
