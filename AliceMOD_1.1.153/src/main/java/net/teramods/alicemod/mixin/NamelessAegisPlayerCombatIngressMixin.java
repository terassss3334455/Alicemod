package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Player-specific combat boundary. Player overrides several LivingEntity methods, so
 * guards on LivingEntity alone do not cover this subclass' own damage implementations.
 * No external-mod class or namespace is used for the decision.
 */
@Mixin(value = Player.class, priority = 2147483647)
public abstract class NamelessAegisPlayerCombatIngressMixin {
    @Unique
    private boolean alicemod$isAttunedPlayer() {
        return NamelessAegisProtection.isSessionProtected((Player)(Object)this);
    }

    @Inject(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockDamageAtPlayerOverride(DamageSource source, float amount,
                                                       CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.shouldBlockDamage((Player)(Object)this, source)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$blockDirectDamageAtPlayerOverride(DamageSource source, float amount, CallbackInfo ci) {
        if (NamelessAegisProtection.shouldBlockDamage((Player)(Object)this, source)) ci.cancel();
    }

    @Inject(method = "isInvulnerableTo(Lnet/minecraft/world/damagesource/DamageSource;)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$reportAttunedPlayerInvulnerability(DamageSource source,
                                                              CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.shouldBlockDamage((Player)(Object)this, source)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "isImmobile()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$denyExternalImmobility(CallbackInfoReturnable<Boolean> cir) {
        if (alicemod$isAttunedPlayer()) cir.setReturnValue(false);
    }

    @Inject(method = "canBeSeenAsEnemy()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$hideFromForeignHostileAi(CallbackInfoReturnable<Boolean> cir) {
        Player self = (Player)(Object)this;
        if (alicemod$isAttunedPlayer()
                && NamelessAegisForeignJarGate.shouldBlock(self, "Player.canBeSeenAsEnemy")) {
            cir.setReturnValue(false);
        }
    }
}
