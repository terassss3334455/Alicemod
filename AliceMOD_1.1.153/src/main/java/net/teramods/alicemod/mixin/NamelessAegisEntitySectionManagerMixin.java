package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PersistentEntitySectionManager.class, priority = -100)
public abstract class NamelessAegisEntitySectionManagerMixin<T extends EntityAccess> {
    @Inject(method = "startTracking(Lnet/minecraft/world/level/entity/EntityAccess;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$rejectDetachedActorSectionAdd(T access, CallbackInfo ci) {
        if (access instanceof Entity entity
                && net.teramods.alicemod.sovereign.SovereignPlayerActorService.shouldRejectWorldRegistration(entity)) ci.cancel();
    }

    @Inject(method = "stopTracking(Lnet/minecraft/world/level/entity/EntityAccess;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardAegisStopTracking(T access, CallbackInfo ci) {
        if (access instanceof Entity entity
                && !net.teramods.alicemod.sovereign.SovereignPlayerActorService.isDetaching(entity)
                && !SovereignBladeTrialService.isInternalRemovalAuthorized(entity)
                && NamelessAegisProtection.shouldBlockEntityManagerRemoval(entity)) ci.cancel();
    }

    @Inject(method = "stopTicking(Lnet/minecraft/world/level/entity/EntityAccess;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardAegisStopTicking(T access, CallbackInfo ci) {
        if (access instanceof Entity entity
                && !net.teramods.alicemod.sovereign.SovereignPlayerActorService.isDetaching(entity)
                && !SovereignBladeTrialService.isInternalRemovalAuthorized(entity)
                && NamelessAegisProtection.shouldBlockRemoval(
                entity, NamelessAegisProtection.rawRemovalReason(entity))) ci.cancel();
    }
}
