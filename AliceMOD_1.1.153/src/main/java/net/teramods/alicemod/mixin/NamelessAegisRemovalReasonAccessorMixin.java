package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Entity.class)
public interface NamelessAegisRemovalReasonAccessorMixin {
    @Accessor("removalReason")
    Entity.RemovalReason alicemod$getRemovalReasonRaw();

    /** Exact-instance fallback used only by the authorized Sovereign finalizer. */
    @Accessor("removalReason")
    void alicemod$setRemovalReasonRaw(Entity.RemovalReason reason);
}
