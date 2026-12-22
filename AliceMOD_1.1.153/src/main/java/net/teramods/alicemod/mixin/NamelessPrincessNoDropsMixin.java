package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.SovereignPrincessDropPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Skip vanilla loot-table and XP work for non-player victims already claimed by the Princess. */
@Mixin(LivingEntity.class)
public abstract class NamelessPrincessNoDropsMixin {
    @Inject(method = "dropAllDeathLoot(Lnet/minecraft/world/damagesource/DamageSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$skipPrincessVictimLoot(DamageSource source, CallbackInfo ci) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (!(self instanceof Player) && SovereignPrincessDropPolicy.suppressesDrops(self)) ci.cancel();
    }

    @Inject(method = "dropExperience()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$skipPrincessVictimExperience(CallbackInfo ci) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (!(self instanceof Player) && SovereignPrincessDropPolicy.suppressesDrops(self)) ci.cancel();
    }
}
