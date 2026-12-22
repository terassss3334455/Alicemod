package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.LivingEntity;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Generic Minecraft Mob target gate: only AliceMOD-owned entities may select an attuned wearer. */
@Mixin(value = Mob.class, priority = 2147483647)
public abstract class NamelessAegisUniversalMobTargetMixin {
    @Inject(method = "setTarget(Lnet/minecraft/world/entity/LivingEntity;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$rejectAttunedPlayerTarget(LivingEntity requestedTarget, CallbackInfo ci) {
        Mob self = (Mob)(Object)this;
        if (NamelessAegisProtection.shouldRejectExternalTarget(self, requestedTarget)) {
            self.setTarget(null);
            ci.cancel();
        }
    }

    @Inject(method = "tick()V", at = @At("HEAD"), require = 0)
    private void alicemod$clearStaleAttunedPlayerTarget(CallbackInfo ci) {
        Mob self = (Mob)(Object)this;
        LivingEntity current = self.getTarget();
        if (current != null && NamelessAegisProtection.shouldRejectExternalTarget(self, current)) {
            self.setTarget(null);
        }
    }
}
