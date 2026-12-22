package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import net.teramods.alicemod.sovereign.SovereignErasureService;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import net.teramods.alicemod.util.PrincessCombat;
import net.teramods.alicemod.util.PrincessProjectileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mod-name-independent protection at Minecraft's shared entity-index removal boundary.
 * This keeps Princess-domain entities stable at Minecraft's shared index boundary.
 */
@Pseudo
@Mixin(value = EntityLookup.class, priority = 2147483647)
public abstract class SovereignProtectedEntityLookupMixin<T extends EntityAccess> {
    @Inject(method = "remove(Lnet/minecraft/world/level/entity/EntityAccess;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$protectOwnedEntityIndex(T access, CallbackInfo ci) {
        if (!(access instanceof Entity entity) || entity instanceof Player) return;
        if (SovereignPriorityController.isFinalizing(entity)
                || SovereignPriorityController.isOwnedCombatAttack(entity)
                || SovereignErasureService.isAuthorizedForRemoval(entity)
                || SovereignBladeTrialService.isInternalRemovalAuthorized(entity)) return;

        boolean protectedProjectile = entity instanceof PrincessProjectileEntity projectile
                && !projectile.isOwnRemovalAuthorized();
        boolean protectedFaction = PrincessCombat.isProtectedFaction(entity);
        boolean insideDomain = NamelessPrincessDomain.contains(entity);
        if (protectedProjectile || protectedFaction || insideDomain) ci.cancel();
    }
}
