package net.teramods.alicemod.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Accesses LivingEntity's synchronized health data key; 1.20.1 has no raw `health` field. */
@Mixin(LivingEntity.class)
public interface LivingEntityHealthAccessor {
    @Accessor("DATA_HEALTH_ID")
    static EntityDataAccessor<Float> alicemod$getHealthDataAccessor() { throw new AssertionError(); }
}
