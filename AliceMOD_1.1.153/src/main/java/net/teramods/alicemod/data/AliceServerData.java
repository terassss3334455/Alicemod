package net.teramods.alicemod.data;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.teramods.alicemod.entity.AliceGraveEntity;
import net.teramods.alicemod.entity.AliceEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Server-wide grave index. It also works when the owner logs out before Alice dies. */
public final class AliceServerData extends SavedData {
    private static final String DATA_NAME = "alicemod_server";
    private final Map<UUID, GraveRecord> graves = new HashMap<>();
    private final Map<UUID, AliceRecord> activeAlices = new HashMap<>();

    public record GraveRecord(UUID entityId, ResourceKey<Level> dimension, BlockPos position) {}
    public record AliceRecord(UUID entityId, ResourceKey<Level> dimension, BlockPos position) {}

    public static AliceServerData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(AliceServerData::load, AliceServerData::new, DATA_NAME);
    }

    public void registerGrave(UUID owner, AliceGraveEntity grave, ServerLevel level) {
        registerGrave(owner, grave.getUUID(), level, grave.blockPosition());
    }

    /** Indexes a block-based grave without requiring a ticking or tracked entity. */
    public void registerGrave(UUID owner, UUID graveId, ServerLevel level, BlockPos position) {
        graves.put(owner, new GraveRecord(graveId, level.dimension(), position.immutable()));
        setDirty();
    }

    public GraveRecord getGrave(UUID owner) { return graves.get(owner); }

    public void clearGrave(UUID owner) {
        if (graves.remove(owner) != null) setDirty();
    }

    /** Indexes a living Alice even while her chunk is unloaded. */
    public void registerAlice(UUID owner, AliceEntity alice, ServerLevel level) {
        activeAlices.put(owner, new AliceRecord(alice.getUUID(), level.dimension(), alice.blockPosition()));
        setDirty();
    }

    public AliceRecord getAlice(UUID owner) { return activeAlices.get(owner); }

    public void updateAlice(UUID owner, AliceEntity alice, ServerLevel level) {
        AliceRecord old = activeAlices.get(owner);
        BlockPos now = alice.blockPosition();
        if (old == null || !old.entityId().equals(alice.getUUID()) || !old.dimension().equals(level.dimension())
                || (old.position().getX() >> 4) != (now.getX() >> 4)
                || (old.position().getZ() >> 4) != (now.getZ() >> 4)) {
            activeAlices.put(owner, new AliceRecord(alice.getUUID(), level.dimension(), now));
            setDirty();
        }
    }

    public void clearAlice(UUID owner) {
        if (activeAlices.remove(owner) != null) setDirty();
    }

    private static AliceServerData load(CompoundTag tag) {
        AliceServerData data = new AliceServerData();
        ListTag list = tag.getList("Graves", CompoundTag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            try {
                UUID owner = entry.getUUID("Owner");
                UUID entity = entry.getUUID("Entity");
                ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION,
                        new ResourceLocation(entry.getString("Dimension")));
                BlockPos pos = new BlockPos(entry.getInt("X"), entry.getInt("Y"), entry.getInt("Z"));
                data.graves.put(owner, new GraveRecord(entity, dimension, pos));
            } catch (RuntimeException ignored) {
                // Ignore malformed records rather than stopping the server from loading the world.
            }
        }
        ListTag aliceList = tag.getList("ActiveAlices", CompoundTag.TAG_COMPOUND);
        for (int i = 0; i < aliceList.size(); i++) {
            CompoundTag entry = aliceList.getCompound(i);
            try {
                UUID owner = entry.getUUID("Owner");
                UUID entity = entry.getUUID("Entity");
                ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION,
                        new ResourceLocation(entry.getString("Dimension")));
                BlockPos pos = new BlockPos(entry.getInt("X"), entry.getInt("Y"), entry.getInt("Z"));
                data.activeAlices.put(owner, new AliceRecord(entity, dimension, pos));
            } catch (RuntimeException ignored) {
                // Ignore one invalid entry and keep the rest of the server data usable.
            }
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, GraveRecord> mapEntry : graves.entrySet()) {
            GraveRecord record = mapEntry.getValue();
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Owner", mapEntry.getKey());
            entry.putUUID("Entity", record.entityId());
            entry.putString("Dimension", record.dimension().location().toString());
            entry.putInt("X", record.position().getX());
            entry.putInt("Y", record.position().getY());
            entry.putInt("Z", record.position().getZ());
            list.add(entry);
        }
        tag.put("Graves", list);
        ListTag aliceList = new ListTag();
        for (Map.Entry<UUID, AliceRecord> mapEntry : activeAlices.entrySet()) {
            AliceRecord record = mapEntry.getValue();
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Owner", mapEntry.getKey());
            entry.putUUID("Entity", record.entityId());
            entry.putString("Dimension", record.dimension().location().toString());
            entry.putInt("X", record.position().getX());
            entry.putInt("Y", record.position().getY());
            entry.putInt("Z", record.position().getZ());
            aliceList.add(entry);
        }
        tag.put("ActiveAlices", aliceList);
        return tag;
    }
}
