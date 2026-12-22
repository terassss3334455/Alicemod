package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityLookup.class, priority = -100)
public abstract class NamelessAegisEntityLookupMixin<T extends EntityAccess> {
    @Inject(method = "add(Lnet/minecraft/world/level/entity/EntityAccess;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$rejectDetachedActorLookupAdd(T entity, CallbackInfo ci) {
        if (entity instanceof net.minecraft.server.level.ServerPlayer player
                && net.teramods.alicemod.sovereign.SovereignPlayerActorService.shouldRejectWorldRegistration(player)) ci.cancel();
    }

    @Inject(method = "remove(Lnet/minecraft/world/level/entity/EntityAccess;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardAegisLookupRemoval(T entity, CallbackInfo ci) {
        if (entity instanceof Entity target
                && !net.teramods.alicemod.sovereign.SovereignPlayerActorService.isDetaching(target)
                && !SovereignBladeTrialService.isInternalRemovalAuthorized(target)
                && NamelessAegisProtection.shouldBlockEntityManagerRemoval(target)) ci.cancel();
    }
}
