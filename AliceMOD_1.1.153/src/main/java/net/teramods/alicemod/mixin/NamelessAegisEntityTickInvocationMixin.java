package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Records the protected player only after the real ServerLevel entity tick call.
 * This uses @Redirect rather than relying solely on @Inject, because external event transformations
 * filters many foreign @Inject bodies while retaining redirect-based hooks.
 */
@Mixin(value = ServerLevel.class, priority = -100)
public abstract class NamelessAegisEntityTickInvocationMixin {
    @Redirect(
            method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tick()V"),
            require = 0
    )
    private void alicemod$markAegisAfterNonPassengerTick(Entity entity) {
        try {
            entity.tick();
        } finally {
            NamelessAegisProtection.markServerEntityTickCompleted(entity);
        }
    }

    @Redirect(
            method = "tickPassenger(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;rideTick()V"),
            require = 0
    )
    private void alicemod$markAegisAfterPassengerTick(Entity entity) {
        try {
            entity.rideTick();
        } finally {
            NamelessAegisProtection.markServerEntityTickCompleted(entity);
        }
    }
}
