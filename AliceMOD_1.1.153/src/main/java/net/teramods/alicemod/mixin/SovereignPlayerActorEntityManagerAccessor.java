package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.Set;
import java.util.UUID;

/** Narrow internal bridge used only by the scoped Divine Aegis detach/reattach transaction. */
@Mixin(value = PersistentEntitySectionManager.class, remap = true)
public interface SovereignPlayerActorEntityManagerAccessor {
    @Invoker(value = "stopTicking", remap = true)
    void alicemod$stopTicking(EntityAccess entity);

    @Invoker(value = "stopTracking", remap = true)
    void alicemod$stopTracking(EntityAccess entity);

    @Invoker(value = "removeSectionIfEmpty", remap = true)
    void alicemod$removeSectionIfEmpty(long sectionPos, EntitySection<Entity> section);

    @Accessor(value = "sectionStorage", remap = true)
    EntitySectionStorage<Entity> alicemod$getSectionStorage();

    @Accessor(value = "knownUuids", remap = true)
    Set<UUID> alicemod$getKnownUuids();
}
