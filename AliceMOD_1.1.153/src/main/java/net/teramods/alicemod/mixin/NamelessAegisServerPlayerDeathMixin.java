package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ServerPlayer has its own die override, so the server path gets an explicit guard. */
@Mixin(value = ServerPlayer.class, priority = 2147483647)
public abstract class NamelessAegisServerPlayerDeathMixin {
    @Inject(method = "die(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardAegisServerPlayerDeath(DamageSource source, CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer)(Object)this;
        if (!NamelessAegisProtection.isDeathProtected(player)) return;
        if (!Float.isFinite(player.getHealth()) || player.getHealth() <= 0.0F) player.setHealth(1.0F);
        ci.cancel();
    }
}
