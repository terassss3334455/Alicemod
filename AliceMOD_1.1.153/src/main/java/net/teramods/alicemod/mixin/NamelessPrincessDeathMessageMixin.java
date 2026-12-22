package net.teramods.alicemod.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.world.damagesource.CombatTracker;
import net.minecraft.world.entity.LivingEntity;
import net.teramods.alicemod.util.PrincessKillAttribution;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Uses confirmed Princess projectile attribution for a technique-specific death line. */
@Mixin(CombatTracker.class)
public abstract class NamelessPrincessDeathMessageMixin {
    @Shadow @Final private LivingEntity mob;

    @Inject(method = "getDeathMessage", at = @At("RETURN"), cancellable = true, require = 0)
    private void alicemod$princessDeathMessage(CallbackInfoReturnable<Component> cir) {
        if (mob == null || mob.level().isClientSide) return;
        int style = PrincessKillAttribution.consumeStyle(mob.getUUID());
        if (style < 0 || style > 8) return;
        cir.setReturnValue(Component.translatable("death.attack.alicemod.princess_" + style,
                mob.getDisplayName()));
    }
}
