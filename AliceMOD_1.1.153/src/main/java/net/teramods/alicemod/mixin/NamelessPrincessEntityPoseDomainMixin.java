package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Entity declares setPose; this keeps external death-pose changes from overriding the domain lock. */
@Mixin(Entity.class)
public abstract class NamelessPrincessEntityPoseDomainMixin {
    @Inject(method = "setPose(Lnet/minecraft/world/entity/Pose;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$denyExternalDyingPose(Pose pose, CallbackInfo ci) {
        Entity self = (Entity)(Object)this;
        if (self instanceof LivingEntity living && !(self instanceof Player)
                && pose == Pose.DYING && NamelessPrincessDomain.contains(living)
                && !SovereignPriorityController.isFinalizing(living)
                && !SovereignPriorityController.isOwnedAbilityAttack(living)) {
            ci.cancel();
        }
    }
}
