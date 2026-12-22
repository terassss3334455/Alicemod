package net.teramods.alicemod.sovereign.runtime;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.item.NamelessSovereignBladeItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AliceMOD-owned read-only shadow world for Sovereign Blade targeting.
 *
 * The runtime world is deliberately not a second mutable Minecraft world. It owns immutable
 * primitive snapshots of every loaded Entity and never stores Entity, Level, Capability, or
 * third-party manager references. Blade logic selects from this snapshot and resolves an exact
 * live object on the server thread only at the point where the existing AliceMOD operation runs.
 *
 * If the runtime is disabled, stale, or cannot resolve the snapshot, the original loaded-level
 * scan is used. This keeps the sword independent from this optional index and avoids altering
 * external MOD registries, entity managers, protection state, or world persistence.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignRuntimeWorldService {
    private static final int CAPTURE_INTERVAL_TICKS = 5;
    private static final int MAX_SNAPSHOT_AGE_TICKS = CAPTURE_INTERVAL_TICKS;
    private static final int MAX_ENTITIES = 100_000;
    private static final Map<MinecraftServer, RuntimeWorldSnapshot> SNAPSHOTS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<String> REPORTED_FAILURES = ConcurrentHashMap.newKeySet();
    private static volatile boolean enabled = true;

    private SovereignRuntimeWorldService() { }

    /** Immutable description of one loaded Entity; contains no live Minecraft object reference. */
    public record EntityRecord(
            UUID uuid,
            int entityId,
            String entityType,
            String dimension,
            double x, double y, double z,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double health, double maxHealth,
            boolean living,
            boolean player,
            boolean alive,
            boolean removed,
            long capturedTick) { }

    /** Immutable snapshot of the currently loaded world graph. */
    public static final class RuntimeWorldSnapshot {
        private final long capturedTick;
        private final List<EntityRecord> records;
        private final Map<UUID, EntityRecord> byUuid;
        private final Map<CellKey, List<EntityRecord>> spatialCells;
        private final List<EntityRecord> largeBounds;
        private final boolean capped;

        private RuntimeWorldSnapshot(long capturedTick, Map<UUID, EntityRecord> records, boolean capped) {
            this.capturedTick = capturedTick;
            this.records = List.copyOf(records.values());
            this.byUuid = Map.copyOf(records);
            this.capped = capped;
            Map<CellKey, List<EntityRecord>> mutableCells = new HashMap<>();
            List<EntityRecord> large = new ArrayList<>();
            for (EntityRecord record : this.records) {
                int minX = cell(record.minX()), minY = cell(record.minY()), minZ = cell(record.minZ());
                int maxX = cell(record.maxX()), maxY = cell(record.maxY()), maxZ = cell(record.maxZ());
                long spanX = (long) maxX - (long) minX + 1L;
                long spanY = (long) maxY - (long) minY + 1L;
                long spanZ = (long) maxZ - (long) minZ + 1L;
                boolean tooLarge = spanX <= 0L || spanY <= 0L || spanZ <= 0L
                        || spanX > 512L || spanY > 512L || spanZ > 512L
                        || spanX * spanY > 512L || spanX * spanY * spanZ > 512L;
                if (tooLarge) {
                    large.add(record);
                    continue;
                }
                for (long x = minX; x <= (long) maxX; x++)
                    for (long y = minY; y <= (long) maxY; y++)
                        for (long z = minZ; z <= (long) maxZ; z++)
                            mutableCells.computeIfAbsent(new CellKey(record.dimension(), (int) x, (int) y, (int) z), ignored -> new ArrayList<>())
                                    .add(record);
            }
            Map<CellKey, List<EntityRecord>> frozen = new HashMap<>();
            mutableCells.forEach((key, value) -> frozen.put(key, List.copyOf(value)));
            this.spatialCells = Map.copyOf(frozen);
            this.largeBounds = List.copyOf(large);
        }

        public long capturedTick() { return capturedTick; }
        public List<EntityRecord> records() { return records; }
        public EntityRecord get(UUID uuid) { return uuid == null ? null : byUuid.get(uuid); }
        public int size() { return records.size(); }
        public boolean capped() { return capped; }

        private List<EntityRecord> nearbyRecords(String dimension, Vec3 center, double radius) {
            double radiusSqr = radius * radius;
            int minX = cell(center.x - radius), minY = cell(center.y - radius), minZ = cell(center.z - radius);
            int maxX = cell(center.x + radius), maxY = cell(center.y + radius), maxZ = cell(center.z + radius);
            long spanX = (long) maxX - (long) minX + 1L;
            long spanY = (long) maxY - (long) minY + 1L;
            long spanZ = (long) maxZ - (long) minZ + 1L;
            boolean broad = spanX <= 0L || spanY <= 0L || spanZ <= 0L
                    || spanX > 4096L || spanY > 4096L || spanZ > 4096L
                    || spanX * spanY > 4096L || spanX * spanY * spanZ > 4096L;
            Map<UUID, EntityRecord> found = new LinkedHashMap<>();
            if (broad) {
                for (EntityRecord record : records)
                    if (record.dimension().equals(dimension) && boxDistanceSqr(record, center) <= radiusSqr)
                        found.put(record.uuid(), record);
                return List.copyOf(found.values());
            }
            for (long x = minX; x <= (long) maxX; x++)
                for (long y = minY; y <= (long) maxY; y++)
                    for (long z = minZ; z <= (long) maxZ; z++) {
                        List<EntityRecord> inCell = spatialCells.get(new CellKey(dimension, (int) x, (int) y, (int) z));
                        if (inCell != null) for (EntityRecord record : inCell) found.put(record.uuid(), record);
                    }
            for (EntityRecord record : largeBounds)
                if (record.dimension().equals(dimension)) found.put(record.uuid(), record);
            found.values().removeIf(record -> boxDistanceSqr(record, center) > radiusSqr);
            return List.copyOf(found.values());
        }
    }

    public static boolean isEnabled() { return enabled; }

    /** Runtime toggle for diagnostics or graceful subsystem shutdown. The blade remains usable. */
    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            synchronized (SNAPSHOTS) { SNAPSHOTS.clear(); }
        }
    }

    public static RuntimeWorldSnapshot snapshot(MinecraftServer server) {
        if (server == null || !enabled) return null;
        synchronized (SNAPSHOTS) { return SNAPSHOTS.get(server); }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event == null || event.phase != TickEvent.Phase.END || event.getServer() == null || !enabled) return;
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % CAPTURE_INTERVAL_TICKS != 0) return;
        try {
            boolean hasHolder = false;
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player != null && !player.isRemoved() && holdsSovereignBlade(player)) {
                    hasHolder = true;
                    break;
                }
            }
            if (!hasHolder) {
                synchronized (SNAPSHOTS) { SNAPSHOTS.remove(server); }
                return;
            }
            captureNow(server);
        } catch (Throwable failure) {
            reportOnce("tick", "Runtime World periodic capture failed; sword will use its vanilla loaded-entity fallback", failure);
        }
    }

    private static boolean holdsSovereignBlade(ServerPlayer player) {
        if (player == null) return false;
        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        return (!main.isEmpty() && main.getItem() instanceof NamelessSovereignBladeItem)
                || (!off.isEmpty() && off.getItem() instanceof NamelessSovereignBladeItem);
    }

    /** Captures every currently loaded Entity across every server dimension, on the server thread. */
    public static RuntimeWorldSnapshot captureNow(MinecraftServer server) {
        if (server == null || !server.isSameThread() || !enabled) return snapshot(server);
        try {
            long now = server.getTickCount();
            Map<UUID, EntityRecord> records = new LinkedHashMap<>();
            boolean capped = false;
            for (ServerLevel level : server.getAllLevels()) {
                for (Entity entity : level.getAllEntities()) {
                    if (entity == null) continue;
                    UUID uuid = entity.getUUID();
                    if (uuid == null || records.containsKey(uuid)) continue;
                    EntityRecord record = snapshotRecord(level, entity, now);
                    if (record != null) records.put(uuid, record);
                    if (records.size() >= MAX_ENTITIES) { capped = true; break; }
                }
                if (capped) break;
            }
            // Divine Aegis No Entity players are deliberately absent from the vanilla
            // EntityLookup/sections. The authenticated PlayerList is their authoritative
            // endpoint, so mirror those connected players into the shadow world as snapshots.
            if (!capped) {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    if (player == null || player.isRemoved() || records.containsKey(player.getUUID())
                            || !(player.level() instanceof ServerLevel playerLevel)) continue;
                    EntityRecord record = snapshotRecord(playerLevel, player, now);
                    if (record != null) records.put(record.uuid(), record);
                    if (records.size() >= MAX_ENTITIES) { capped = true; break; }
                }
            }
            RuntimeWorldSnapshot next = new RuntimeWorldSnapshot(now, records, capped);
            synchronized (SNAPSHOTS) { SNAPSHOTS.put(server, next); }
            return next;
        } catch (Throwable failure) {
            reportOnce("capture", "Runtime World snapshot creation failed; sword will use its vanilla loaded-entity fallback", failure);
            return snapshot(server);
        }
    }

    private static EntityRecord snapshotRecord(ServerLevel level, Entity entity, long tick) {
        if (level == null || entity == null || entity.isRemoved()) return null;
        try {
            UUID uuid = entity.getUUID();
            if (uuid == null || !Double.isFinite(entity.getX()) || !Double.isFinite(entity.getY())
                    || !Double.isFinite(entity.getZ())) return null;
            AABB box = entity.getBoundingBox();
            if (box == null || !Double.isFinite(box.minX) || !Double.isFinite(box.minY)
                    || !Double.isFinite(box.minZ) || !Double.isFinite(box.maxX)
                    || !Double.isFinite(box.maxY) || !Double.isFinite(box.maxZ)) return null;
            boolean living = entity instanceof LivingEntity;
            double health = living ? ((LivingEntity) entity).getHealth() : 0.0D;
            double maxHealth = living ? ((LivingEntity) entity).getMaxHealth() : 0.0D;
            return new EntityRecord(uuid, entity.getId(), entityTypeKey(entity),
                    level.dimension().location().toString(), entity.getX(), entity.getY(), entity.getZ(),
                    box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ,
                    health, maxHealth, living, entity instanceof Player,
                    entity.isAlive(), entity.isRemoved(), tick);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Returns all exact live objects represented by the current shadow snapshot. */
    public static List<Entity> allLoadedEntities(MinecraftServer server, Entity owner) {
        return query(server, owner, ignored -> true, "all");
    }

    /** Uses snapshot AABBs to reduce the radial candidate set before resolving live objects. */
    public static List<Entity> nearbyLoadedEntities(MinecraftServer server, Entity owner,
                                                     Vec3 center, double radius) {
        if (center == null || !Double.isFinite(radius) || radius < 0.0D)
            return allLoadedEntities(server, owner);
        if (server == null || owner == null || !(owner.level() instanceof ServerLevel ownerLevel)
                || ownerLevel.getServer() != server || !server.isSameThread() || !enabled) return fallback(server);
        RuntimeWorldSnapshot current = freshSnapshot(server);
        if (current == null) return fallback(server);
        List<EntityRecord> records = current.nearbyRecords(ownerLevel.dimension().location().toString(), center, radius);
        return resolveRecords(server, records, owner, "nearby");
    }

    /** Uses snapshot AABBs as a first-pass ray index; callers re-check live bounds before acting. */
    public static List<Entity> rayLoadedEntities(MinecraftServer server, Entity owner,
                                                  Vec3 start, Vec3 end, double inflate) {
        if (start == null || end == null) return allLoadedEntities(server, owner);
        final double expansion = Double.isFinite(inflate) ? Math.max(0.0D, Math.min(128.0D, inflate)) : 0.0D;
        return query(server, owner, record -> {
            try {
                return recordBox(record).inflate(expansion).clip(start, end).isPresent();
            } catch (Throwable ignored) { return true; }
        }, "ray");
    }

    private interface RecordPredicate { boolean test(EntityRecord record); }

    private static List<Entity> query(MinecraftServer server, Entity owner,
                                      RecordPredicate predicate, String queryKind) {
        RuntimeWorldSnapshot current = freshSnapshot(server);
        if (current == null) return fallback(server);
        List<EntityRecord> selected = new ArrayList<>();
        try {
            for (EntityRecord record : current.records()) if (predicate.test(record)) selected.add(record);
        } catch (Throwable failure) {
            reportOnce(queryKind, "Runtime World record selection failed; sword will use its vanilla loaded-entity fallback", failure);
            return fallback(server);
        }
        return resolveRecords(server, selected, owner, queryKind);
    }

    private static RuntimeWorldSnapshot freshSnapshot(MinecraftServer server) {
        if (server == null || !server.isSameThread() || !enabled) return null;
        RuntimeWorldSnapshot current = snapshot(server);
        long now = server.getTickCount();
        if (current == null || now - current.capturedTick() >= MAX_SNAPSHOT_AGE_TICKS) {
            current = captureNow(server);
            if (current == null || now - current.capturedTick() >= MAX_SNAPSHOT_AGE_TICKS) return null;
        }
        return current;
    }

    private static List<Entity> resolveRecords(MinecraftServer server, List<EntityRecord> records,
                                               Entity owner, String queryKind) {
        if (server == null || !server.isSameThread() || !enabled) return fallback(server);
        try {
            Map<String, ServerLevel> levels = new HashMap<>();
            for (ServerLevel level : server.getAllLevels())
                levels.put(level.dimension().location().toString(), level);
            List<Entity> resolved = new ArrayList<>(records.size());
            int selectedRecords = records.size();
            for (EntityRecord record : records) {
                ServerLevel level = levels.get(record.dimension());
                if (level == null) continue;
                Entity live = null;
                // PlayerList also resolves the exact connected ServerPlayer while Divine
                // Aegis has removed that player from ordinary world entity indexes.
                if (record.player()) {
                    ServerPlayer connected = server.getPlayerList().getPlayer(record.uuid());
                    if (connected != null && connected.level() == level) live = connected;
                }
                if (live == null) {
                    try { live = level.getEntity(record.entityId()); } catch (Throwable ignored) { }
                }
                if (live == null || !record.uuid().equals(live.getUUID())) {
                    try { live = level.getEntity(record.uuid()); } catch (Throwable ignored) { live = null; }
                }
                if (live == null || live.getId() != record.entityId()
                        || live.level() != level || !record.uuid().equals(live.getUUID())
                        || !record.entityType().equals(entityTypeKey(live))) continue;
                resolved.add(live);
            }
            if (selectedRecords > 0 && resolved.isEmpty()) return fallback(server);
            if (selectedRecords >= 8 && resolved.size() * 4 < selectedRecords * 3)
                return fallback(server);
            return List.copyOf(resolved);
        } catch (Throwable failure) {
            reportOnce(queryKind, "Runtime World query failed; sword will use its vanilla loaded-entity fallback", failure);
            return fallback(server);
        }
    }

    private record CellKey(String dimension, int x, int y, int z) { }

    private static int cell(double coordinate) {
        if (!Double.isFinite(coordinate)) return 0;
        return (int) Math.floor(coordinate / 16.0D);
    }

    private static List<Entity> fallback(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return List.of();
        try {
            List<Entity> result = new ArrayList<>();
            int count = 0;
            Set<UUID> seen = new LinkedHashSet<>();
            for (ServerLevel level : server.getAllLevels()) {
                for (Entity entity : level.getAllEntities()) {
                    if (entity != null && seen.add(entity.getUUID())) result.add(entity);
                    if (++count >= MAX_ENTITIES) return List.copyOf(result);
                }
            }
            // Keep Actor-backed Divine Aegis players targetable when the optional shadow
            // index is disabled or fails; PlayerList remains the authoritative live source.
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player != null && !player.isRemoved() && seen.add(player.getUUID())) result.add(player);
                if (++count >= MAX_ENTITIES) break;
            }
            return List.copyOf(result);
        } catch (Throwable failure) {
            reportOnce("fallback", "Runtime World fallback scan was incomplete", failure);
            return List.of();
        }
    }

    private static String entityTypeKey(Entity entity) {
        ResourceLocation key = entity == null ? null : BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return key == null ? (entity == null ? "unknown" : entity.getType().toString()) : key.toString();
    }

    private static AABB recordBox(EntityRecord record) {
        return new AABB(record.minX(), record.minY(), record.minZ(),
                record.maxX(), record.maxY(), record.maxZ());
    }

    private static double boxDistanceSqr(EntityRecord record, Vec3 point) {
        double dx = point.x < record.minX() ? record.minX() - point.x
                : point.x > record.maxX() ? point.x - record.maxX() : 0.0D;
        double dy = point.y < record.minY() ? record.minY() - point.y
                : point.y > record.maxY() ? point.y - record.maxY() : 0.0D;
        double dz = point.z < record.minZ() ? record.minZ() - point.z
                : point.z > record.maxZ() ? point.z - record.maxZ() : 0.0D;
        return dx * dx + dy * dy + dz * dz;
    }

    private static void reportOnce(String key, String message, Throwable failure) {
        if (REPORTED_FAILURES.add(key)) AliceMOD.LOGGER.warn(message, failure);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (event == null || event.getServer() == null) return;
        synchronized (SNAPSHOTS) { SNAPSHOTS.remove(event.getServer()); }
    }
}
