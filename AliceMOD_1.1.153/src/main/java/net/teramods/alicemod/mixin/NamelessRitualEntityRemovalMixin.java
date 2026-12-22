package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.NamelessRitualProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stops direct KILLED removals (for example /kill) while the arrival overlay is active. */
@Mixin(Entity.class)
public abstract class NamelessRitualEntityRemovalMixin {
    @Inject(method = "remove", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$protectRitualPlayerFromDirectKill(Entity.RemovalReason reason, CallbackInfo ci) {
        if (reason != Entity.RemovalReason.KILLED) return;
        if ((Object) this instanceof ServerPlayer player
                && NamelessRitualProtection.shouldProtect(player)) {
            ci.cancel();
        }
    }
}
