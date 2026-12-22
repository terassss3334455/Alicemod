package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only access to the vanilla lifecycle callback for one exact Entity instance. */
@Mixin(value = Entity.class, remap = true)
public interface SovereignEntityLevelCallbackAccessor {
    @Accessor(value = "levelCallback", remap = true)
    EntityInLevelCallback alicemod$getLevelCallback();
}
