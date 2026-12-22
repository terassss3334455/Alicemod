package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * An attuned Nameless Aegis wearer remains a real ServerPlayer for networking, camera,
 * inventory and world lifecycle, but is removed from ordinary foreign combat targeting.
 * The server-attuned session remains protected if a foreign mutation removes the chestplate.
 * This does not unregister the player or alter the player list.
 */
@Mixin(value = Entity.class, priority = 2147483647)
public abstract class NamelessAegisNonEntityProjectionMixin {
    @Unique
    private boolean alicemod$isProjectedAegisPlayer() {
        Entity self = (Entity)(Object)this;
        return self instanceof Player player && NamelessAegisProtection.isSessionProtected(player);
    }

    @Inject(method = "isAttackable()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$removeFromAttackableEntitySet(CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isProjectedAegisPlayer()
                && NamelessAegisForeignJarGate.shouldBlock((Player)(Object)this, "Entity.isAttackable")) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "isPickable()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$removeFromEntityPicking(CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isProjectedAegisPlayer()
                && NamelessAegisForeignJarGate.shouldBlock((Player)(Object)this, "Entity.isPickable")) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "canBeCollidedWith()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$removeCombatCollisionTarget(CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isProjectedAegisPlayer()
                && NamelessAegisForeignJarGate.shouldBlock((Player)(Object)this, "Entity.canBeCollidedWith")) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "canBeHitByProjectile()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$ignoreProjectileTargetAcquisition(CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isProjectedAegisPlayer()
                && NamelessAegisForeignJarGate.shouldBlock((Player)(Object)this, "Entity.canBeHitByProjectile")) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "isPushable()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$removeExternalEntityPush(CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isProjectedAegisPlayer()
                && NamelessAegisForeignJarGate.shouldBlock((Player)(Object)this, "Entity.isPushable")) {
            cir.setReturnValue(false);
        }
    }

}
