package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EntitySection.class, priority = -100)
public abstract class NamelessAegisEntitySectionMixin<T extends EntityAccess> {
    @Inject(method = "remove(Lnet/minecraft/world/level/entity/EntityAccess;)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardAegisSectionRemoval(T access, CallbackInfoReturnable<Boolean> cir) {
        if (access instanceof Entity entity
                && !SovereignBladeTrialService.isInternalRemovalAuthorized(entity)
                && NamelessAegisProtection.shouldBlockRemoval(
                entity, NamelessAegisProtection.rawRemovalReason(entity))) cir.setReturnValue(false);
    }
}
