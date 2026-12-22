package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class NamelessAegisDeathMixin {
    @Inject(method = "die(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$preventAegisDeath(DamageSource source, CallbackInfo ci) {
        if ((Object)this instanceof Player player && NamelessAegisProtection.isDeathProtected(player)) {
            if (!Float.isFinite(player.getHealth()) || player.getHealth() <= 0.0F) player.setHealth(1.0F);
            ci.cancel();
        }
    }
}
