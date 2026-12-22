package net.teramods.alicemod.sovereign;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.network.NetworkHandler;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Instance-scoped isolation. The owning JAR is retained as diagnostic/adapter metadata only;
 * neither the JAR, namespace, EntityType nor Java class is ever used as a deny-list key.
 * Unknown JARs are not reflectively class-initialized: known integrations are handled by
 * the generic exact-target terminal engine after the identity is sealed.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignAggressiveIsolation {
    public static final String IDENTITY_TOKEN_TAG = "AliceMOD.SovereignErasedInstanceToken";
    private static final String FRESH_SPAWN_EGG_TAG = "AliceMOD.SovereignFreshSpawnEggInstance";
    private static final java.util.Set<String> REPORTED = ConcurrentHashMap.newKeySet();
    // Session-local mirror closes the ingress window even if a SavedData write/read is interrupted.
    // The persistent ledger remains authoritative across restarts.
    private static final java.util.Set<UUID> LIVE_TOMBSTONE_UUIDS = ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> LIVE_TOMBSTONE_TOKENS = ConcurrentHashMap.newKeySet();
    private static final UUID ZERO_UUID = new UUID(0L, 0L);
    private static final java.util.IdentityHashMap<Object, String> RUNTIME_OBJECT_IDENTITIES = new java.util.IdentityHashMap<>();
    private static final int MAX_RUNTIME_OBJECT_IDENTITIES = 2048;
    private static final int MAX_LINEAGE_SCAN_ENTITIES = 32768;
    private static final int MAX_LINEAGE_ALIASES = 4096;
    private static final int MAX_LINEAGE_GENERATIONS = 8;

    private SovereignAggressiveIsolation() { }

    public static SovereignIsolationSavedData.Lock describe(Entity target, String identityToken) {
        String typeId = "";
        String namespace = "";
        try {
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType());
            if (key != null) {
                typeId = key.toString();
                namespace = key.getNamespace();
            }
        } catch (Throwable ignored) { }
        return new SovereignIsolationSavedData.Lock(target.getUUID(), identityToken, typeId,
                target.getClass().getName(), namespace, sourceLocation(target.getClass()));
    }

    /** Stamps the live entity before terminal removal; the tag follows copied entity NBT if it is respawned. */
    public static String prepareIdentity(Entity target) {
        if (target == null || target instanceof net.minecraft.world.entity.player.Player) return "";
        try {
            var data = target.getPersistentData();
            String token = data.getString(IDENTITY_TOKEN_TAG);
            boolean valid = false;
            if (!token.isBlank()) {
                try { UUID.fromString(token); valid = true; }
                catch (IllegalArgumentException ignored) { valid = false; }
            }
            if (!valid) {
                token = UUID.randomUUID().toString();
                data.putString(IDENTITY_TOKEN_TAG, token);
            }
            return token;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.warn("Could not attach a persistent instance identity to {}: {}",
                    target.getType(), failure.toString());
            return "";
        }
    }

    /**
     * Identity bridge for manager-owned objects that are not Minecraft Entities and have no UUID.
     * Supply a stable key from that manager (for example its immutable actor/instance key) if a
     * reconstructed Java object must be recognized as the same logical individual. Without such a
     * key, the token is tied to this exact object reference for this server process only.
     */
    public static String prepareManagedIdentity(Object instance, String stableKey) {
        return prepareManagedIdentity(instance, "generic", stableKey);
    }

    public static String prepareManagedIdentity(Object instance, String adapterId, String stableKey) {
        if (instance == null) return "";
        if (instance instanceof Entity entity) return prepareIdentity(entity);
        if (stableKey != null && !stableKey.isBlank()) {
            String raw = (adapterId == null ? "generic" : adapterId) + "|" + instance.getClass().getName() + "|" + stableKey;
            return "managed:" + sha256(raw);
        }
        synchronized (RUNTIME_OBJECT_IDENTITIES) {
            String existing = RUNTIME_OBJECT_IDENTITIES.get(instance);
            if (existing != null) return existing;
            String token = "runtime:" + UUID.randomUUID();
            RUNTIME_OBJECT_IDENTITIES.put(instance, token);
            while (RUNTIME_OBJECT_IDENTITIES.size() > MAX_RUNTIME_OBJECT_IDENTITIES) {
                Object oldest = RUNTIME_OBJECT_IDENTITIES.keySet().iterator().next();
                RUNTIME_OBJECT_IDENTITIES.remove(oldest);
            }
            return token;
        }
    }

    public static boolean sealManagedObject(ServerLevel level, Object instance, String stableKey) {
        return sealManagedObject(level, instance, "generic", stableKey);
    }

    public static boolean sealManagedObject(ServerLevel level, Object instance, String adapterId, String stableKey) {
        if (level == null || instance == null || instance instanceof Entity) return false;
        String token = prepareManagedIdentity(instance, adapterId, stableKey);
        if (token.isBlank()) return false;
        String source = sourceLocation(instance.getClass());
        var lock = new SovereignIsolationSavedData.Lock(null, token, "", instance.getClass().getName(), "", source);
        boolean fresh = SovereignIsolationSavedData.get(level).mark(lock);
        if (fresh) {
            NetworkHandler.broadcastSovereignIsolation(ZERO_UUID, token, "", instance.getClass().getName(), "", source);
            AliceMOD.LOGGER.warn("Sovereign managed-object tombstone committed class={} identity={}",
                    instance.getClass().getName(), token);
        }
        return fresh;
    }

    public static boolean isManagedObjectBlocked(ServerLevel level, Object instance, String stableKey) {
        return isManagedObjectBlocked(level, instance, "generic", stableKey);
    }

    public static boolean isManagedObjectBlocked(ServerLevel level, Object instance, String adapterId, String stableKey) {
        if (level == null || instance == null || instance instanceof Entity) return false;
        String token = prepareManagedIdentity(instance, adapterId, stableKey);
        return !token.isBlank() && SovereignIsolationSavedData.get(level).blocks(null, token);
    }

    /** True only when the candidate carries an explicit UUID/token pointer to this exact parent. */
    public static boolean linksToInstance(Entity candidate, Entity parent) {
        if (candidate == null || parent == null || candidate == parent || isFreshSpawnEggInstance(candidate)) return false;
        try {
            if (candidate.getUUID().equals(parent.getUUID())) return true;
            // Runtime ownership is also an explicit relationship: passenger trees and
            // projectile owners do not always serialize their parent UUID into NBT.
            if (candidate.getVehicle() == parent
                    || parent.getSelfAndPassengers().anyMatch(vehicle -> candidate.getVehicle() == vehicle)) return true;
            if (hasDirectRuntimeLineageReference(candidate, parent.getUUID(),
                    parent.getPersistentData().getString(IDENTITY_TOKEN_TAG), parent)) return true;
            var data = candidate.getPersistentData();
            UUID parentId = parent.getUUID();
            String parentToken = parent.getPersistentData().getString(IDENTITY_TOKEN_TAG);
            for (String key : UUID_LINEAGE_KEYS) {
                if (data.hasUUID(key) && parentId.equals(data.getUUID(key))) return true;
                if (data.contains(key) && data.getTagType(key) == net.minecraft.nbt.Tag.TAG_STRING) {
                    String value = data.getString(key);
                    if (value.equalsIgnoreCase(parentId.toString())) return true;
                }
            }
            if (!parentToken.isBlank()) {
                for (String key : TOKEN_LINEAGE_KEYS) {
                    if (data.contains(key) && data.getTagType(key) == net.minecraft.nbt.Tag.TAG_STRING
                            && parentToken.equals(data.getString(key))) return true;
                }
                if (parentToken.equals(data.getString(IDENTITY_TOKEN_TAG))) return true;
            }
            // Some mods serialize parent links under private/nested NBT key names. Search
            // values recursively for this exact UUID/token; never infer from type or distance.
            java.util.Set<UUID> nestedUuids = new java.util.HashSet<>();
            java.util.Set<String> nestedTokens = new java.util.HashSet<>();
            collectIdentityReferences(data, nestedUuids, nestedTokens);
            if (nestedUuids.contains(parentId) || (!parentToken.isBlank() && nestedTokens.contains(parentToken))) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    /**
     * Read only direct, explicitly named ownership fields from this exact instance.
     * This catches mods that keep owner/parent/source as Java object references instead
     * of serializing NBT. No arbitrary object graph or unrelated static field is inspected.
     */
    private static boolean hasDirectRuntimeLineageReference(Entity candidate, UUID targetUuid,
                                                            String targetToken, Entity targetRef) {
        if (candidate == null) return false;
        try {
            Entity vehicle = candidate.getVehicle();
            if (matchesExactIdentity(vehicle, targetUuid, targetToken, targetRef)) return true;
            if (candidate instanceof net.minecraft.world.entity.projectile.Projectile projectile
                    && matchesExactIdentity(projectile.getOwner(), targetUuid, targetToken, targetRef)) return true;
        } catch (Throwable ignored) { }
        int inspected = 0;
        for (Class<?> type = candidate.getClass(); type != null && type != Entity.class
                && type != Object.class && inspected < 128; type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (++inspected > 128) return false;
                int modifiers = field.getModifiers();
                if (java.lang.reflect.Modifier.isStatic(modifiers) || field.isSynthetic()
                        || !isRuntimeLineageField(field.getName())) continue;
                try {
                    if (!field.trySetAccessible()) continue;
                    Object value = field.get(candidate);
                    if (matchesRuntimeIdentityValue(value, targetUuid, targetToken, targetRef)) return true;
                    if (value instanceof java.util.Collection<?> collection) {
                        int checked = 0;
                        for (Object item : collection) {
                            if (++checked > 128) break;
                            if (matchesRuntimeIdentityValue(item, targetUuid, targetToken, targetRef)) return true;
                        }
                    } else if (value instanceof java.util.Map<?, ?> map) {
                        int checked = 0;
                        for (var entry : map.entrySet()) {
                            if (++checked > 128) break;
                            if (matchesRuntimeIdentityValue(entry.getKey(), targetUuid, targetToken, targetRef)
                                    || matchesRuntimeIdentityValue(entry.getValue(), targetUuid, targetToken, targetRef)) return true;
                        }
                    }
                } catch (Throwable ignored) { }
            }
        }
        return false;
    }

    private static boolean isRuntimeLineageField(String raw) {
        String name = raw == null ? "" : raw.replace("_", "").replace("$", "")
                .toLowerCase(java.util.Locale.ROOT);
        return name.contains("owner") || name.contains("parent") || name.contains("source")
                || name.contains("root") || name.contains("origin") || name.contains("summon")
                || name.contains("spawnedby") || name.contains("creator") || name.contains("linked")
                || name.contains("original") || name.contains("controller") || name.contains("master")
                || name.contains("boss") || name.contains("bound") || name.contains("attached")
                || name.contains("related") || name.contains("anchor") || name.contains("tether");
    }

    private static boolean matchesRuntimeIdentityValue(Object value, UUID targetUuid,
                                                        String targetToken, Entity targetRef) {
        if (value == null) return false;
        if (value == targetRef) return true;
        if (value instanceof Entity entity) return matchesExactIdentity(entity, targetUuid, targetToken, targetRef);
        if (value instanceof UUID uuid) return targetUuid != null && targetUuid.equals(uuid);
        if (value instanceof String text) {
            if (targetToken != null && !targetToken.isBlank() && targetToken.equals(text)) return true;
            try { return targetUuid != null && targetUuid.equals(UUID.fromString(text)); }
            catch (IllegalArgumentException ignored) { return false; }
        }
        return false;
    }

    private static boolean matchesExactIdentity(Entity entity, UUID targetUuid,
                                                String targetToken, Entity targetRef) {
        if (entity == null) return false;
        if (entity == targetRef) return true;
        try {
            if (targetUuid != null && targetUuid.equals(entity.getUUID())) return true;
            String token = entity.getPersistentData().getString(IDENTITY_TOKEN_TAG);
            return targetToken != null && !targetToken.isBlank() && targetToken.equals(token);
        } catch (Throwable ignored) { return false; }
    }

    private static void collectIdentityReferences(net.minecraft.nbt.Tag tag, java.util.Set<UUID> uuids,
                                                  java.util.Set<String> tokens) {
        if (tag == null) return;
        if (tag instanceof net.minecraft.nbt.CompoundTag compound) {
            for (String key : compound.getAllKeys()) {
                net.minecraft.nbt.Tag value = compound.get(key);
                if (isLineageKey(key)) collectIdentityValues(value, uuids, tokens);
                else collectIdentityReferences(value, uuids, tokens);
            }
        } else if (tag instanceof net.minecraft.nbt.ListTag list) {
            for (int i = 0; i < list.size(); i++) collectIdentityReferences(list.get(i), uuids, tokens);
        }
    }

    /** Once under an explicitly lineage-named NBT field, inspect its nested value payload. */
    private static void collectIdentityValues(net.minecraft.nbt.Tag tag, java.util.Set<UUID> uuids,
                                              java.util.Set<String> tokens) {
        if (tag == null) return;
        if (tag instanceof net.minecraft.nbt.CompoundTag compound) {
            for (String key : compound.getAllKeys()) collectIdentityValues(compound.get(key), uuids, tokens);
        } else if (tag instanceof net.minecraft.nbt.ListTag list) {
            for (int i = 0; i < list.size(); i++) collectIdentityValues(list.get(i), uuids, tokens);
        } else if (tag instanceof net.minecraft.nbt.StringTag stringTag) {
            String valueText = stringTag.getAsString();
            try { uuids.add(UUID.fromString(valueText)); tokens.add(valueText); }
            catch (IllegalArgumentException ignored) {
                if (valueText.startsWith("managed:") || valueText.startsWith("runtime:")) tokens.add(valueText);
            }
        } else if (tag instanceof net.minecraft.nbt.IntArrayTag intArray) {
            int[] ints = intArray.getAsIntArray();
            if (ints.length == 4) {
                long most = ((long)ints[0] << 32) | (ints[1] & 0xffffffffL);
                long least = ((long)ints[2] << 32) | (ints[3] & 0xffffffffL);
                uuids.add(new UUID(most, least));
            }
        }
    }

    private static String sha256(String value) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) out.append(String.format(java.util.Locale.ROOT, "%02x", b));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            return Integer.toHexString(value.hashCode());
        }
    }

    /**
     * Commit the identity tombstone at the beginning of finalization, not after physical
     * removal. This closes the respawn window while external managers are still processing
     * the target's death callbacks.
     */
    public static int sealAndPurge(ServerLevel level, Entity target, String identityToken) {
        if (level == null || target == null || target instanceof net.minecraft.world.entity.player.Player) return 0;
        String token = identityToken == null || identityToken.isBlank() ? prepareIdentity(target) : identityToken;
        // A UUID-only tombstone is still valid when an unusual Entity implementation
        // does not expose Forge persistent data. The identity token is an extra lineage key.
        SovereignIsolationSavedData.Lock lock = describe(target, token);
        // Register in memory before touching SavedData. Ingress remains closed even if a
        // storage callback fails or another mod transiently blocks the save operation.
        LIVE_TOMBSTONE_UUIDS.add(target.getUUID());
        if (token != null && !token.isBlank()) LIVE_TOMBSTONE_TOKENS.add(token);
        boolean fresh;
        try {
            fresh = SovereignIsolationSavedData.get(level).mark(lock);
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("Could not persist exact Sovereign instance tombstone for {}", target.getUUID(), failure);
            return 0;
        }
        if (fresh) {
            NetworkHandler.broadcastSovereignIsolation(target.getUUID(), token, lock.typeId(), lock.className(),
                    lock.namespace(), lock.sourceJar());
            if (isTombstoneDiagnosticsEnabled()) {
                AliceMOD.LOGGER.warn("Sovereign instance tombstone committed: uuid={} token={} type={} class={} source={}",
                        target.getUUID(), token, lock.typeId(), lock.className(), lock.sourceJar());
            }
        }
        // Suppress already-materialized corpse/shell/representation entities only if their own
        // persistent NBT contains this exact target UUID/token. Fresh spawn-egg entities are exempt.
        int aliases = purgeExplicitLinkedRepresentations(level, target);
        // No blanket JAR scan or foreign-manager mutation; only exact UUID/token lineage is sealed and purged.
        return (fresh ? 1 : 0) + aliases;
    }

    private static boolean isTombstoneDiagnosticsEnabled() {
        try { return AliceConfig.TOMBSTONE_DIAGNOSTICS_ENABLED.get(); }
        catch (Throwable unavailableConfig) { return false; }
    }

    private static int purgeExplicitLinkedRepresentations(ServerLevel level, Entity target) {
        return purgeLinkedRepresentations(level, target);
    }

    /**
     * Transitive exact-lineage purge across the loaded entity set. Each next generation
     * must carry a UUID/token edge or a live vehicle/projectile-owner relationship to
     * an already matched member. No type, namespace, JAR, or proximity match is used.
     */
    public static int purgeLinkedRepresentations(ServerLevel level, Entity root) {
        if (level == null || root == null || root instanceof net.minecraft.world.entity.player.Player) return 0;
        long perfStarted = net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.beginSubsystemTiming();
        int removed = 0;
        try {
            removed = purgeLinkedRepresentationsMeasured(level, root);
            return removed;
        } finally {
            net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.endSubsystemTiming(
                    net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.Subsystem.LINEAGE_PURGE,
                    perfStarted, removed);
        }
    }

    private static int purgeLinkedRepresentationsMeasured(ServerLevel level, Entity root) {
        java.util.List<Entity> loaded = new java.util.ArrayList<>();
        int scanned = 0;
        try {
            for (Entity candidate : level.getAllEntities()) {
                if (candidate == null) continue;
                if (++scanned > MAX_LINEAGE_SCAN_ENTITIES) break;
                loaded.add(candidate);
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.warn("Could not enumerate loaded entities for exact lineage cleanup of {}: {}",
                    root.getUUID(), failure.toString());
            return 0;
        }

        java.util.Set<Entity> visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        java.util.List<Entity> frontier = java.util.List.of(root);
        int removed = 0;
        int aliases = 0;
        SovereignIsolationSavedData saved;
        try { saved = SovereignIsolationSavedData.get(level); }
        catch (Throwable failure) {
            AliceMOD.LOGGER.error("Could not open exact lineage ledger while purging {}", root.getUUID(), failure);
            return 0;
        }

        for (int depth = 0; depth < MAX_LINEAGE_GENERATIONS && !frontier.isEmpty()
                && aliases < MAX_LINEAGE_ALIASES; depth++) {
            java.util.List<Entity> next = new java.util.ArrayList<>();
            for (Entity candidate : loaded) {
                if (candidate == root || visited.contains(candidate)
                        || candidate instanceof net.minecraft.world.entity.player.Player
                        || NamelessAegisProtection.isDeathProtected(candidate)
                        || isFreshSpawnEggInstance(candidate)
                        || SovereignDigitalErasureService.isActiveTarget(candidate)) continue;
                boolean linked = false;
                for (Entity parent : frontier) {
                    if (linksToInstance(candidate, parent)) { linked = true; break; }
                }
                if (!linked) continue;

                visited.add(candidate);
                next.add(candidate);
                aliases++;
                String aliasToken = prepareIdentity(candidate);
                boolean newAlias = saved.markAlias(candidate.getUUID(), aliasToken,
                        candidate.getClass().getName(), sourceLocation(candidate.getClass()));
                if (newAlias) {
                    NetworkHandler.broadcastSovereignIsolation(candidate.getUUID(), aliasToken,
                            safeTypeId(candidate), candidate.getClass().getName(), namespaceOf(candidate),
                            sourceLocation(candidate.getClass()));
                }
                // The alias tombstone is already persisted above. Use the same no-drops
                // erasure queue as the world sweep instead of a one-shot direct remove().
                try {
                    boolean complete = SovereignErasureService.eraseLinkedRepresentation(candidate, root.getUUID());
                    if (complete || SovereignErasureService.isPending(candidate)) removed++;
                } catch (Throwable failure) {
                    AliceMOD.LOGGER.debug("Could not queue exact linked representation {}: {}",
                            candidate.getUUID(), failure.toString());
                }
                if (aliases >= MAX_LINEAGE_ALIASES) break;
            }
            frontier = next;
        }
        if (scanned > MAX_LINEAGE_SCAN_ENTITIES) {
            AliceMOD.LOGGER.warn("Exact lineage cleanup scan capped at {} loaded entities for {}",
                    MAX_LINEAGE_SCAN_ENTITIES, root.getUUID());
        }
        if (aliases >= MAX_LINEAGE_ALIASES) {
            AliceMOD.LOGGER.warn("Exact lineage cleanup alias cap {} reached for {}",
                    MAX_LINEAGE_ALIASES, root.getUUID());
        }
        return removed;
    }

    /**
     * Periodic world-level sweep for entities reconstructed after the original target's
     * first purge pass. It consults only exact tombstone UUIDs/tokens and records newly
     * discovered aliases, so descendants can be caught on the next pass even when their
     * immediate parent was already removed from vanilla lookup.
     */
    public static int purgeAllBlockedRepresentations(ServerLevel level) {
        if (level == null) return 0;
        long perfStarted = net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.beginSubsystemTiming();
        int removed = 0;
        try {
            removed = purgeAllBlockedRepresentationsMeasured(level);
            return removed;
        } finally {
            net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.endSubsystemTiming(
                    net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.Subsystem.LINEAGE_SWEEP,
                    perfStarted, removed);
        }
    }

    private static int purgeAllBlockedRepresentationsMeasured(ServerLevel level) {
        java.util.List<Entity> loaded = new java.util.ArrayList<>();
        int scanned = 0;
        try {
            for (Entity candidate : level.getAllEntities()) {
                if (candidate == null) continue;
                if (++scanned > MAX_LINEAGE_SCAN_ENTITIES) break;
                loaded.add(candidate);
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.warn("Could not enumerate loaded entities for tombstone sweep: {}", failure.toString());
            return 0;
        }
        int removed = 0;
        for (Entity candidate : loaded) {
            if (candidate instanceof net.minecraft.world.entity.player.Player
                    || NamelessAegisProtection.isDeathProtected(candidate)
                    || isFreshSpawnEggInstance(candidate)
                    || SovereignDigitalErasureService.isActiveTarget(candidate)) continue;
            if (!isBlocked(level, candidate)) continue;
            try {
                boolean complete = SovereignErasureService.eraseLinkedRepresentation(candidate, candidate.getUUID());
                if (complete || SovereignErasureService.isPending(candidate)) removed++;
            } catch (Throwable failure) {
                AliceMOD.LOGGER.debug("Could not queue tombstoned representation {}: {}",
                        candidate.getUUID(), failure.toString());
            }
        }
        if (scanned > MAX_LINEAGE_SCAN_ENTITIES) {
            AliceMOD.LOGGER.warn("Tombstone sweep capped at {} loaded entities", MAX_LINEAGE_SCAN_ENTITIES);
        }
        return removed;
    }

    private static boolean hasTombstonedRuntimeLineageReference(Entity candidate,
                                                                  SovereignIsolationSavedData saved) {
        if (candidate == null || saved == null) return false;
        java.util.List<Entity> references = new java.util.ArrayList<>();
        try {
            if (candidate.getVehicle() != null) references.add(candidate.getVehicle());
            if (candidate instanceof net.minecraft.world.entity.projectile.Projectile projectile
                    && projectile.getOwner() != null) references.add(projectile.getOwner());
        } catch (Throwable ignored) { }
        int inspected = 0;
        for (Class<?> type = candidate.getClass(); type != null && type != Entity.class
                && type != Object.class && inspected < 128; type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (++inspected > 128) return false;
                int modifiers = field.getModifiers();
                if (java.lang.reflect.Modifier.isStatic(modifiers) || field.isSynthetic()
                        || !isRuntimeLineageField(field.getName())) continue;
                try {
                    if (!field.trySetAccessible()) continue;
                    Object value = field.get(candidate);
                    if (isTombstonedRuntimeValue(value, saved)) return true;
                    if (value instanceof java.util.Collection<?> collection) {
                        int checked = 0;
                        for (Object item : collection) {
                            if (++checked > 128) break;
                            if (isTombstonedRuntimeValue(item, saved)) return true;
                        }
                    } else if (value instanceof java.util.Map<?, ?> map) {
                        int checked = 0;
                        for (var entry : map.entrySet()) {
                            if (++checked > 128) break;
                            if (isTombstonedRuntimeValue(entry.getKey(), saved)
                                    || isTombstonedRuntimeValue(entry.getValue(), saved)) return true;
                        }
                    }
                } catch (Throwable ignored) { }
            }
        }
        for (Entity entity : references) if (isTombstonedRuntimeValue(entity, saved)) return true;
        return false;
    }

    private static boolean isTombstonedRuntimeValue(Object value, SovereignIsolationSavedData saved) {
        if (value instanceof Entity entity) {
            try {
                return saved.blocks(entity.getUUID(), entity.getPersistentData().getString(IDENTITY_TOKEN_TAG));
            } catch (Throwable ignored) { return false; }
        }
        if (value instanceof UUID uuid) return saved.containsUuid(uuid);
        if (value instanceof String text) {
            if (saved.containsIdentityToken(text)) return true;
            try { return saved.containsUuid(UUID.fromString(text)); }
            catch (IllegalArgumentException ignored) { return false; }
        }
        return false;
    }

    private static void persistRuntimeAlias(Entity candidate, SovereignIsolationSavedData saved) {
        if (candidate == null) return;
        String token = prepareIdentity(candidate);
        LIVE_TOMBSTONE_UUIDS.add(candidate.getUUID());
        if (token != null && !token.isBlank()) LIVE_TOMBSTONE_TOKENS.add(token);
        if (saved != null && saved.markAlias(candidate.getUUID(), token, candidate.getClass().getName(),
                sourceLocation(candidate.getClass()))) {
            NetworkHandler.broadcastSovereignIsolation(candidate.getUUID(), token,
                    safeTypeId(candidate), candidate.getClass().getName(), namespaceOf(candidate),
                    sourceLocation(candidate.getClass()));
        }
    }

    private static String safeTypeId(Entity entity) {
        try { var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()); return key == null ? "" : key.toString(); }
        catch (Throwable ignored) { return ""; }
    }

    private static String namespaceOf(Entity entity) {
        try { var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()); return key == null ? "" : key.getNamespace(); }
        catch (Throwable ignored) { return ""; }
    }

    public static int sealAndPurge(ServerLevel level, Entity target) {
        return sealAndPurge(level, target, prepareIdentity(target));
    }

    /**
     * Spawn-egg creation is a new individual even when it uses an already-erased EntityType.
     * Mark it before the entity enters ServerLevel so the generic identity gate can distinguish
     * this fresh instance from a reconstructed erased individual.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void markFreshSpawnEgg(MobSpawnEvent.FinalizeSpawn event) {
        if (event == null || event.getSpawnType() != MobSpawnType.SPAWN_EGG) return;
        Entity entity = event.getEntity();
        if (entity == null || entity instanceof net.minecraft.world.entity.player.Player) return;
        try {
            var data = entity.getPersistentData();
            data.remove(IDENTITY_TOKEN_TAG);
            data.remove(FRESH_SPAWN_EGG_TAG);
            SovereignPrincessDropPolicy.clearMarker(entity);
            // Set the one-shot exception before touching optional SavedData. Even a storage
            // fault must not turn a legitimate fresh spawn-egg individual into an old one.
            data.putBoolean(FRESH_SPAWN_EGG_TAG, true);
            // A spawn egg creates a distinct individual even if copied nested NBT carried
            // owner/parent/root/identity metadata. Strip only lineage-named fields.
            SovereignIsolationSavedData ledger = null;
            try {
                if (entity.level() instanceof ServerLevel level) ledger = SovereignIsolationSavedData.get(level);
            } catch (Throwable unavailableLedger) {
                AliceMOD.LOGGER.warn("Spawn-egg lineage cleanup is using NBT-key-only mode: {}", unavailableLedger.toString());
            }
            stripInheritedLineage(data, ledger);
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("Could not mark fresh spawn-egg identity for {}: {}",
                    entity.getType(), failure.toString());
        }
    }

    public static boolean isFreshSpawnEggInstance(Entity entity) {
        if (entity == null) return false;
        try { return entity.getPersistentData().getBoolean(FRESH_SPAWN_EGG_TAG); }
        catch (Throwable ignored) { return false; }
    }

    /** Consume the one-shot spawn exception after ingress listeners have evaluated it. */
    public static void consumeFreshSpawnEggMarker(Entity entity) {
        if (entity == null) return;
        try { entity.getPersistentData().remove(FRESH_SPAWN_EGG_TAG); }
        catch (Throwable ignored) { }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void consumeFreshSpawnEggMarker(EntityJoinLevelEvent event) {
        if (event == null || !isFreshSpawnEggInstance(event.getEntity())) return;
        consumeFreshSpawnEggMarker(event.getEntity());
    }

    private static void stripInheritedLineage(net.minecraft.nbt.Tag tag, SovereignIsolationSavedData ledger) {
        if (tag instanceof net.minecraft.nbt.CompoundTag compound) {
            for (String key : java.util.List.copyOf(compound.getAllKeys())) {
                net.minecraft.nbt.Tag value = compound.get(key);
                if (isLineageKey(key)) {
                    compound.remove(key);
                    continue;
                }
                stripInheritedLineage(value, ledger);
            }
        } else if (tag instanceof net.minecraft.nbt.ListTag list) {
            for (int i = list.size() - 1; i >= 0; i--) {
                net.minecraft.nbt.Tag value = list.get(i);
                if (isTombstonedIdentityValue(value, ledger)) list.remove(i);
                else stripInheritedLineage(value, ledger);
            }
        }
    }

    private static boolean isTombstonedIdentityValue(net.minecraft.nbt.Tag tag,
                                                      SovereignIsolationSavedData ledger) {
        if (tag == null || ledger == null) return false;
        if (tag instanceof net.minecraft.nbt.StringTag stringTag) {
            String value = stringTag.getAsString();
            if (ledger.containsIdentityToken(value)) return true;
            try { return ledger.containsUuid(UUID.fromString(value)); }
            catch (IllegalArgumentException ignored) { return false; }
        }
        if (tag instanceof net.minecraft.nbt.IntArrayTag intArray) {
            int[] ints = intArray.getAsIntArray();
            if (ints.length != 4) return false;
            long most = ((long) ints[0] << 32) | (ints[1] & 0xffffffffL);
            long least = ((long) ints[2] << 32) | (ints[3] & 0xffffffffL);
            return ledger.containsUuid(new UUID(most, least));
        }
        return false;
    }

    private static boolean isLineageKey(String raw) {
        if (raw == null || raw.isBlank()) return false;
        String key = raw.replace("_", "").replace("-", "").replace(".", "")
                .toLowerCase(java.util.Locale.ROOT);
        if (key.equals("identitytoken") || key.equals("instancetoken") || key.equals("lineagetoken")
                || key.equals("erasedinstancetoken") || key.equals("sovereignerasedinstancetoken")
                || key.endsWith("sovereignerasedinstancetoken") || key.endsWith("freshspawnegginstance")) return true;
        return key.contains("owner") || key.contains("parent") || key.contains("source")
                || key.contains("root") || key.contains("origin") || key.contains("spawner")
                || key.contains("controller") || key.contains("master") || key.contains("linked")
                || key.contains("original") || key.contains("bound") || key.contains("summoner")
                || key.contains("spawnedby") || key.contains("creator")
                || key.equals("entityuuid") || key.equals("entityid") || key.equals("targetuuid")
                || key.equals("targetid");
    }

    private static final String[] UUID_LINEAGE_KEYS = {
            "Owner", "OwnerUUID", "OwnerId", "OwnerID", "Parent", "ParentUUID", "ParentId", "ParentID",
            "Source", "SourceUUID", "SourceId", "SourceID", "Boss", "BossUUID", "BossId", "BossID",
            "Summoner", "SummonerUUID", "SummonerId", "SummonerID", "Root", "RootUUID", "RootId", "RootID",
            "Origin", "OriginUUID", "OriginId", "OriginID", "Spawner", "SpawnerUUID", "SpawnerId",
            "Controller", "ControllerUUID", "Master", "MasterUUID", "LinkedEntity", "LinkedEntityUUID",
            "Original", "OriginalUUID", "OriginalEntity", "OriginalEntityUUID", "BoundEntity", "BoundEntityUUID",
            "TargetUUID", "TargetId", "EntityUUID", "EntityId", "LinkedUUID", "LinkedId",
            "SpawnedByUUID", "SpawnedBy", "CreatorUUID", "CreatedByUUID", "OwnerEntityUUID",
            "ParentEntityUUID", "SourceEntityUUID", "RootEntityUUID", "OriginalOwnerUUID",
            "owner_uuid", "owner_id", "parent_uuid", "parent_id", "source_uuid", "source_id",
            "boss_uuid", "boss_id", "summoner_uuid", "summoner_id", "root_uuid", "root_id",
            "origin_uuid", "origin_id", "spawner_uuid", "controller_uuid", "master_uuid",
            "target_uuid", "entity_uuid", "linked_uuid", "spawned_by_uuid", "creator_uuid",
            "parent_entity_uuid", "source_entity_uuid", "owner_entity_uuid", "original_uuid",
            "root_entity_uuid", "bound_entity_uuid"
    };
    private static final String[] TOKEN_LINEAGE_KEYS = {
            "InstanceToken", "IdentityToken", "LineageToken", "ParentIdentityToken", "ParentInstanceToken",
            "OwnerIdentityToken", "OwnerInstanceToken", "RootIdentityToken", "RootInstanceToken",
            "SourceIdentityToken", "SourceInstanceToken", "OriginalIdentityToken", "ErasedInstanceToken",
            "AliceMOD.SovereignErasedInstanceToken", "instance_token", "identity_token", "lineage_token",
            "parent_identity_token", "parent_instance_token", "owner_identity_token", "owner_instance_token",
            "root_identity_token", "root_instance_token", "source_identity_token", "source_instance_token",
            "original_identity_token", "erased_instance_token"
    };

    /**
     * Generic exact-instance gate. It does not inspect EntityType, namespace, class or JAR.
     * A different entity is rejected only when its own UUID/token or an explicit owner/parent/root
     * reference resolves to a tombstoned instance. Directly linked shells are persisted as aliases,
     * allowing their later generations to be rejected as the same logical family member.
     */
    /**
     * One common reappearance gate for Forge JoinLevelEvent and ServerLevel's final add methods.
     * Spawn-egg instances are explicitly fresh and bypass old-instance tombstones.
     */
    public static boolean shouldRejectReappearance(ServerLevel level, Entity candidate) {
        if (level == null || candidate == null || isFreshSpawnEggInstance(candidate)) return false;
        // The exact original object is intentionally retained during the 60-tick digital
        // disintegration. A replacement with the same UUID is not this exact object.
        if (SovereignDigitalErasureService.isActiveTarget(candidate)) return false;
        return isBlocked(level, candidate);
    }

    public static boolean isBlocked(ServerLevel level, Entity candidate) {
        if (level == null || candidate == null || candidate instanceof net.minecraft.world.entity.player.Player
                || isFreshSpawnEggInstance(candidate)) return false;
        SovereignIsolationSavedData saved;
        try { saved = SovereignIsolationSavedData.get(level); }
        catch (Throwable failure) {
            AliceMOD.LOGGER.error("Could not open exact Sovereign identity ledger", failure);
            return isLiveTombstoned(candidate);
        }
        String token = "";
        try { token = candidate.getPersistentData().getString(IDENTITY_TOKEN_TAG); }
        catch (Throwable ignored) { }
        try {
            if (LIVE_TOMBSTONE_UUIDS.contains(candidate.getUUID())
                    || (!token.isBlank() && LIVE_TOMBSTONE_TOKENS.contains(token))) return true;
            if (saved.blocks(candidate.getUUID(), token)) return true;
            if (hasLiveTombstonedReference(candidate) || hasTombstonedRuntimeLineageReference(candidate, saved)) {
                persistRuntimeAlias(candidate, saved);
                return true;
            }
            java.util.Set<UUID> linkedUuids = new java.util.LinkedHashSet<>();
            java.util.Set<String> linkedTokens = new java.util.LinkedHashSet<>();
            var data = candidate.getPersistentData();
            for (String key : UUID_LINEAGE_KEYS) {
                if (data.hasUUID(key)) linkedUuids.add(data.getUUID(key));
                else if (data.contains(key) && data.getTagType(key) == net.minecraft.nbt.Tag.TAG_STRING) {
                    try { linkedUuids.add(UUID.fromString(data.getString(key))); } catch (IllegalArgumentException ignored) { }
                }
            }
            for (String key : TOKEN_LINEAGE_KEYS) {
                if (data.contains(key) && data.getTagType(key) == net.minecraft.nbt.Tag.TAG_STRING) {
                    String linked = data.getString(key);
                    if (!linked.isBlank()) linkedTokens.add(linked);
                }
            }
            collectIdentityReferences(data, linkedUuids, linkedTokens);
            if (!saved.blocksAny(linkedUuids, linkedTokens)) return false;

            // Propagate only after direct lineage proof; never infer identity from class or proximity.
            persistRuntimeAlias(candidate, saved);
            return true;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("Could not evaluate generic exact-instance identity gate for {}", candidate.getUUID(), failure);
            return false;
        }
    }

    /** Session-local fallback when world SavedData temporarily cannot be read. */
    private static boolean isLiveTombstoned(Entity candidate) {
        if (candidate == null) return false;
        try {
            if (LIVE_TOMBSTONE_UUIDS.contains(candidate.getUUID())) return true;
            String token = candidate.getPersistentData().getString(IDENTITY_TOKEN_TAG);
            if (!token.isBlank() && LIVE_TOMBSTONE_TOKENS.contains(token)) return true;
            return hasLiveTombstonedReference(candidate);
        } catch (Throwable ignored) { return false; }
    }

    private static boolean hasLiveTombstonedReference(Entity candidate) {
        if (candidate == null) return false;
        java.util.Set<UUID> uuids = new java.util.HashSet<>();
        java.util.Set<String> tokens = new java.util.HashSet<>();
        try { collectIdentityReferences(candidate.getPersistentData(), uuids, tokens); }
        catch (Throwable ignored) { }
        for (UUID uuid : uuids) if (LIVE_TOMBSTONE_UUIDS.contains(uuid)) return true;
        for (String token : tokens) if (LIVE_TOMBSTONE_TOKENS.contains(token)) return true;
        int inspected = 0;
        for (Class<?> type = candidate.getClass(); type != null && type != Entity.class
                && type != Object.class && inspected < 128; type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (++inspected > 128) return false;
                int modifiers = field.getModifiers();
                if (java.lang.reflect.Modifier.isStatic(modifiers) || field.isSynthetic()
                        || !isRuntimeLineageField(field.getName())) continue;
                try {
                    if (!field.trySetAccessible()) continue;
                    Object value = field.get(candidate);
                    if (isLiveTombstonedValue(value)) return true;
                    if (value instanceof java.util.Collection<?> collection) {
                        int checked = 0;
                        for (Object item : collection) {
                            if (++checked > 128) break;
                            if (isLiveTombstonedValue(item)) return true;
                        }
                    } else if (value instanceof java.util.Map<?, ?> map) {
                        int checked = 0;
                        for (var entry : map.entrySet()) {
                            if (++checked > 128) break;
                            if (isLiveTombstonedValue(entry.getKey()) || isLiveTombstonedValue(entry.getValue())) return true;
                        }
                    }
                } catch (Throwable ignored) { }
            }
        }
        try {
            if (candidate.getVehicle() != null && isLiveTombstonedValue(candidate.getVehicle())) return true;
            if (candidate instanceof net.minecraft.world.entity.projectile.Projectile projectile
                    && projectile.getOwner() != null && isLiveTombstonedValue(projectile.getOwner())) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    private static boolean isLiveTombstonedValue(Object value) {
        if (value instanceof Entity entity) {
            try {
                String token = entity.getPersistentData().getString(IDENTITY_TOKEN_TAG);
                return LIVE_TOMBSTONE_UUIDS.contains(entity.getUUID())
                        || (!token.isBlank() && LIVE_TOMBSTONE_TOKENS.contains(token));
            } catch (Throwable ignored) { return false; }
        }
        if (value instanceof UUID uuid) return LIVE_TOMBSTONE_UUIDS.contains(uuid);
        if (value instanceof String text) {
            if (LIVE_TOMBSTONE_TOKENS.contains(text)) return true;
            try { return LIVE_TOMBSTONE_UUIDS.contains(UUID.fromString(text)); }
            catch (IllegalArgumentException ignored) { return false; }
        }
        return false;
    }

    public static void syncTo(ServerPlayer player) {
        if (player == null) return;
        ServerLevel level = player.serverLevel();
        for (SovereignIsolationSavedData.Lock lock : SovereignIsolationSavedData.get(level).snapshot()) {
            NetworkHandler.sendSovereignIsolation(player,
                    lock.entityUuid() == null ? ZERO_UUID : lock.entityUuid(), lock.identityToken(),
                    lock.typeId(), lock.className(), lock.namespace(), lock.sourceJar());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void rejectRecreatedEntity(EntityJoinLevelEvent event) {
        if (event == null || !(event.getLevel() instanceof ServerLevel level)) return;
        Entity candidate = event.getEntity();
        if (!shouldRejectReappearance(level, candidate)) return;
        event.setCanceled(true);
        String identity = candidate.getUUID() + "|" + candidate.getPersistentData().getString(IDENTITY_TOKEN_TAG);
        if (REPORTED.add(identity)) AliceMOD.LOGGER.warn(
                "Sovereign exact-instance isolation rejected reappearance: type={} class={} uuid={}",
                candidate.getType(), candidate.getClass().getName(), candidate.getUUID());
        try { if (!candidate.isAddedToWorld()) SovereignErasureService.eraseLoadedEntity(candidate, null); }
        catch (Throwable ignored) { }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void syncOnLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) syncTo(player);
    }

    /** Public exact CodeSource lookup shared by the explicit module-isolation adapter. */
    public static String sourceLocationOf(Class<?> type) {
        return type == null ? "" : sourceLocation(type);
    }

    private static String sourceLocation(Class<?> type) {
        try {
            var domain = type.getProtectionDomain();
            var source = domain == null ? null : domain.getCodeSource();
            var location = source == null ? null : source.getLocation();
            return location == null ? "" : location.toExternalForm();
        } catch (Throwable ignored) { return ""; }
    }
}
