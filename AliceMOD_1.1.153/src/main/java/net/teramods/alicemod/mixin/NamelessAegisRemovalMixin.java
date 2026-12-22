package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Entity.class, priority = -100)
public abstract class NamelessAegisRemovalMixin {
    @Inject(method = "remove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$keepAttunedAegisPlayerPresent(Entity.RemovalReason reason, CallbackInfo ci) {
        if ((Object)this instanceof Player player
                && NamelessAegisProtection.shouldBlockEntityRemovalCall(player, reason)) ci.cancel();
    }
}
