package net.teramods.alicemod.uecs.adapter;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.registries.ForgeRegistries;
import net.teramods.alicemod.uecs.PresenceAdapter;
import net.teramods.alicemod.uecs.model.PresenceKey;
import net.teramods.alicemod.uecs.model.PresenceKind;
import net.teramods.alicemod.uecs.model.PresenceObservation;
import net.teramods.alicemod.uecs.model.PresenceState;

import java.util.EnumSet;
import java.util.Map;

public final class EntityPresenceAdapter implements PresenceAdapter<Entity> {
    @Override public PresenceKind kind() { return PresenceKind.ENTITY; }
    @Override public boolean supports(Object subject) { return subject instanceof Entity; }

    @Override
    public PresenceObservation observe(Entity entity, long serverTick) {
        ResourceLocation registry = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
        String registryId = registry == null ? "unknown" : registry.toString();
        String modId = registry == null ? "unknown" : registry.getNamespace();
        boolean client = entity.level().isClientSide;
        String side = client ? "client" : "server";
        String classLoader = entity.getClass().getClassLoader() == null ? "<bootstrap>"
                : entity.getClass().getClassLoader().getClass().getName();
        return new PresenceObservation(
                new PresenceKey(PresenceKind.ENTITY, side + ":" + entity.getUUID()),
                entity.getClass().getName(), classLoader, modId, registryId,
                entity.level().dimension().location().toString(), null, entity.getId(),
                EnumSet.of(PresenceState.CREATED, PresenceState.REGISTERED, PresenceState.ACTIVE),
                Map.of("side", side, "runtimeId", Integer.toString(entity.getId()),
                        "removedFlag", Boolean.toString(entity.isRemoved()),
                        "classLoaderIdentity", Integer.toHexString(System.identityHashCode(entity.getClass().getClassLoader())),
                        "moduleName", entity.getClass().getModule().getName() == null ? "unnamed" : entity.getClass().getModule().getName()), serverTick);
    }
}
