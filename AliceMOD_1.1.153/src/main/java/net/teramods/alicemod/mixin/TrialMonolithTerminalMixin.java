package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import net.teramods.alicemod.sovereign.NamelessAegisTerminalGuard;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "io.github.kosianodangoo.trialmonolith.common.helper.EntityHelper", remap = false, priority = 2147483647)
public abstract class TrialMonolithTerminalMixin {
    @Inject(method = "isImmuneToSoulDamage(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$skipSoulImmunity(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) cir.setReturnValue(true);
        else if (SovereignPriorityController.isOwnedAbilityAttack(entity) || SovereignPriorityController.isFinalizing(entity) || NamelessPrincessDomain.contains(entity)) cir.setReturnValue(false);
    }
    @Inject(method = "isSoulProtected(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$skipSoulProtection(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) cir.setReturnValue(true);
        else if (SovereignPriorityController.isOwnedAbilityAttack(entity) || SovereignPriorityController.isFinalizing(entity) || NamelessPrincessDomain.contains(entity)) cir.setReturnValue(false);
    }
    @Inject(method = "cannotBeRemoved(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$allowScopedTerminalRemoval(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) cir.setReturnValue(true);
        else if ((SovereignPriorityController.isOwnedAbilityAttack(entity) || SovereignPriorityController.isFinalizing(entity) || NamelessPrincessDomain.contains(entity))
                && !(entity instanceof net.minecraft.world.entity.player.Player)) cir.setReturnValue(false);
    }
    @Inject(method = "shouldBypassProtection(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$grantScopedBypass(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) cir.setReturnValue(false);
        else if (SovereignPriorityController.isOwnedAbilityAttack(entity) || SovereignPriorityController.isFinalizing(entity) || NamelessPrincessDomain.contains(entity)) cir.setReturnValue(true);
    }
    @Inject(method = "onSoulRemove(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$preservePlayerConnection(Entity entity, CallbackInfo ci) {
        if (entity instanceof net.minecraft.world.entity.player.Player) ci.cancel();
    }

    @Inject(method = "setSoulDamageForce(Lnet/minecraft/world/entity/Entity;F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$denyAegisForcedSoulDamage(Entity entity, float amount, CallbackInfo ci) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) ci.cancel();
    }
    @Inject(method = "addSoulDamageForce(Lnet/minecraft/world/entity/Entity;F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$denyAegisAddedForcedSoulDamage(Entity entity, float amount, CallbackInfo ci) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) ci.cancel();
    }
    @Inject(method = "setSoulDamage(Lnet/minecraft/world/entity/Entity;F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$denyAegisSoulDamage(Entity entity, float amount, CallbackInfo ci) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) ci.cancel();
    }
    @Inject(method = "addSoulDamage(Lnet/minecraft/world/entity/Entity;F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$denyAegisAddedSoulDamage(Entity entity, float amount, CallbackInfo ci) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) ci.cancel();
    }
    @Inject(method = "onSoulDeath(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void alicemod$denyAegisSoulDeath(Entity entity, CallbackInfo ci) {
        if (NamelessAegisTerminalGuard.isSessionProtected(entity)) ci.cancel();
    }

}
