package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only bridge to the ServerLevel-owned entity section manager. */
@Mixin(value = ServerLevel.class, remap = true)
public interface SovereignPlayerActorServerLevelAccessor {
    @Accessor(value = "entityManager", remap = true)
    PersistentEntitySectionManager<Entity> alicemod$getEntityManager();
}
