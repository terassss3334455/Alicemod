package net.teramods.alicemod.sovereign;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Persistent tombstones for one exact erased instance, never for an EntityType or JAR. */
public final class SovereignIsolationSavedData extends SavedData {
    // v2 deliberately ignores the old v1 type/class deny-list that hid whole mods and UIs.
    private static final String DATA_NAME = "alicemod_sovereign_instance_tombstones_v2";
    private final LinkedHashMap<String, Lock> locks = new LinkedHashMap<>();
    private final Set<UUID> entityUuids = new HashSet<>();
    private final Set<String> identityTokens = new HashSet<>();

    public record Lock(UUID entityUuid, String identityToken, String typeId, String className,
                       String namespace, String sourceJar) { }

    private SovereignIsolationSavedData() { }

    private boolean alicemod$blockedForeignLedgerWrite(String operation) {
        return NamelessAegisForeignJarGate.shouldBlockManagedActorMutation(
                this, "sovereign-instance-tombstone-ledger", "alicemod", operation);
    }

    public static SovereignIsolationSavedData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                SovereignIsolationSavedData::load, SovereignIsolationSavedData::new, DATA_NAME);
    }

    private static SovereignIsolationSavedData load(CompoundTag tag) {
        SovereignIsolationSavedData data = new SovereignIsolationSavedData();
        ListTag list = tag.getList("Instances", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            UUID uuid = item.hasUUID("EntityUUID") ? item.getUUID("EntityUUID") : null;
            String token = item.getString("IdentityToken");
            if (uuid == null && token.isBlank()) continue;
            Lock lock = new Lock(uuid, token, item.getString("Type"), item.getString("Class"),
                    item.getString("Namespace"), item.getString("SourceJar"));
            data.locks.put(data.key(lock), lock);
            if (uuid != null) data.entityUuids.add(uuid);
            if (!token.isBlank()) data.identityTokens.add(token);
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Lock lock : locks.values()) {
            CompoundTag item = new CompoundTag();
            if (lock.entityUuid() != null) item.putUUID("EntityUUID", lock.entityUuid());
            item.putString("IdentityToken", safe(lock.identityToken()));
            item.putString("Type", safe(lock.typeId()));
            item.putString("Class", safe(lock.className()));
            item.putString("Namespace", safe(lock.namespace()));
            item.putString("SourceJar", safe(lock.sourceJar()));
            list.add(item);
        }
        tag.put("Instances", list);
        return tag;
    }

    public boolean mark(Lock lock) {
        if (alicemod$blockedForeignLedgerWrite("SovereignIsolationSavedData.mark")) return false;
        if (lock == null || (lock.entityUuid() == null && safe(lock.identityToken()).isBlank())) return false;
        String key = key(lock);
        if (locks.containsKey(key)) return false;
        locks.put(key, lock);
        if (lock.entityUuid() != null) entityUuids.add(lock.entityUuid());
        if (!safe(lock.identityToken()).isBlank()) identityTokens.add(lock.identityToken());
        setDirty();
        return true;
    }

    /** A new UUID is rejected only when the erased entity's private identity tag was copied with it. */
    public boolean blocks(UUID entityUuid, String identityToken) {
        String token = safe(identityToken);
        return containsUuid(entityUuid) || containsIdentityToken(token);
    }

    public boolean containsUuid(UUID entityUuid) {
        return entityUuid != null && entityUuids.contains(entityUuid);
    }

    public boolean containsIdentityToken(String identityToken) {
        String token = safe(identityToken);
        return !token.isBlank() && identityTokens.contains(token);
    }

    /** Any exact parent/owner/root identity can link a newly materialized shell to an erased instance. */
    public boolean blocksAny(java.util.Collection<UUID> linkedUuids, java.util.Collection<String> linkedTokens) {
        if (linkedUuids != null) {
            for (UUID linked : linkedUuids) if (linked != null && entityUuids.contains(linked)) return true;
        }
        if (linkedTokens != null) {
            for (String linked : linkedTokens) {
                String token = safe(linked);
                if (!token.isBlank() && identityTokens.contains(token)) return true;
            }
        }
        return false;
    }

    /** Persist an alias discovered on a directly-linked child so later generations of that child are also rejected. */
    public boolean markAlias(UUID aliasUuid, String aliasToken, String className, String sourceJar) {
        if (alicemod$blockedForeignLedgerWrite("SovereignIsolationSavedData.markAlias")) return false;
        if (aliasUuid == null && safe(aliasToken).isBlank()) return false;
        return mark(new Lock(aliasUuid, aliasToken, "", className, "", sourceJar));
    }

    private void reindex() {
        entityUuids.clear();
        identityTokens.clear();
        for (Lock lock : locks.values()) {
            if (lock.entityUuid() != null) entityUuids.add(lock.entityUuid());
            if (!safe(lock.identityToken()).isBlank()) identityTokens.add(lock.identityToken());
        }
    }

    public java.util.List<Lock> snapshot() { return java.util.List.copyOf(locks.values()); }

    private String key(Lock lock) {
        String uuid = lock.entityUuid() == null ? "" : lock.entityUuid().toString();
        return uuid + "|" + safe(lock.identityToken());
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
