package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Makes vanilla Mob target selectors reject Aegis-attuned players for every non-AliceMOD attacker. */
@Mixin(value = TargetingConditions.class, priority = 2147483647)
public abstract class NamelessAegisTargetingConditionsMixin {
    @Inject(method = "test(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/LivingEntity;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$rejectProjectedPlayer(LivingEntity attacker, LivingEntity target,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (NamelessAegisProtection.shouldRejectExternalTarget(attacker, target)) cir.setReturnValue(false);
    }
}
