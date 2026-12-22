package net.teramods.alicemod.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SynchedEntityData.class, priority = -100)
public abstract class NamelessAegisSynchedEntityDataMixin {
    @Shadow @Final private Entity entity;

    @Inject(method = "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private <T> void alicemod$guardAegisHealthSet(EntityDataAccessor<T> accessor, T value, CallbackInfo ci) {
        if (accessor != null && NamelessAegisProtection.shouldRejectHealthDataWrite(entity, accessor.getId(), value)) {
            ci.cancel();
            NamelessAegisProtection.repairRejectedHealthDataWrite(entity);
        }
    }

    @Inject(method = "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private <T> void alicemod$guardAegisForcedHealthSet(EntityDataAccessor<T> accessor, T value,
                                                        boolean force, CallbackInfo ci) {
        if (accessor != null && NamelessAegisProtection.shouldRejectHealthDataWrite(entity, accessor.getId(), value)) {
            ci.cancel();
            NamelessAegisProtection.repairRejectedHealthDataWrite(entity);
        }
    }

    @Inject(method = "assignValue(Lnet/minecraft/network/syncher/SynchedEntityData$DataItem;Lnet/minecraft/network/syncher/SynchedEntityData$DataValue;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private <T> void alicemod$guardAegisAssignedHealthValue(SynchedEntityData.DataItem<T> item,
                                                            SynchedEntityData.DataValue<?> value,
                                                            CallbackInfo ci) {
        if (item != null && value != null && NamelessAegisProtection.shouldRejectHealthDataWrite(
                entity, item.getAccessor().getId(), value.value())) {
            ci.cancel();
            NamelessAegisProtection.repairRejectedHealthDataWrite(entity);
        }
    }
}
