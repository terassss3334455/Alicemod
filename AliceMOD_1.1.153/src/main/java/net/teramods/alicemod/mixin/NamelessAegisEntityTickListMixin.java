package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.EntityTickList;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityTickList.class, priority = -100)
public abstract class NamelessAegisEntityTickListMixin {
    @Inject(method = "add(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$rejectDetachedActorTickAdd(Entity entity, CallbackInfo ci) {
        if (net.teramods.alicemod.sovereign.SovereignPlayerActorService.shouldRejectWorldRegistration(entity)) ci.cancel();
    }

    @Inject(method = "remove(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardAegisTickRemoval(Entity entity, CallbackInfo ci) {
        if (entity instanceof Player
                && !net.teramods.alicemod.sovereign.SovereignPlayerActorService.isDetaching(entity)
                && NamelessAegisProtection.shouldBlockDirectEntityDeletion(entity)) ci.cancel();
    }
}
