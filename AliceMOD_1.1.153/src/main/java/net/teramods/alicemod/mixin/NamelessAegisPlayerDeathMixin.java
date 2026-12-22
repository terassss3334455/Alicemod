package net.teramods.alicemod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Player overrides LivingEntity#die; guard that concrete override as well. */
@Mixin(value = Player.class, priority = 2147483647)
public abstract class NamelessAegisPlayerDeathMixin {
    @Inject(method = "die(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardAegisPlayerDeath(DamageSource source, CallbackInfo ci) {
        Player player = (Player)(Object)this;
        if (!NamelessAegisProtection.isDeathProtected(player)) return;
        if (!Float.isFinite(player.getHealth()) || player.getHealth() <= 0.0F) player.setHealth(1.0F);
        ci.cancel();
    }
}
