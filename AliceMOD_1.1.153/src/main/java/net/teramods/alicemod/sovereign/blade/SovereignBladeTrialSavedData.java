package net.teramods.alicemod.sovereign.blade;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent authoritative HP/life state, attack history and display metadata owned solely
 * by the separately registered Trial Blade. Sword-managed entities never enter the common
 * SovereignEntityLifeService ledger.
 */
public final class SovereignBladeTrialSavedData extends SavedData {
    private static final String DATA_NAME = "alicemod_sovereign_blade_trial";
    private static final int MAX_TARGETS = 4096;
    private static final int MAX_HITS_PER_TARGET = 24;
    private static final int MAX_DISPLAY_NAME_CHARS = 256;
    public static final double DEFAULT_MAX_HP = 100.0D;
    public static final double DEFAULT_ATTACK_DAMAGE = 100.0D;

    public static final int ACTIVE = 0;
    public static final int ERASING = 1;
    public static final int ERASED = 2;
    public static final int PLAYER_LOGICAL_DEATH = 3;
    public static final int REMOVAL_PENDING = 4;
    public static final int REMOVAL_UNCONFIRMED = 5;

    private final LinkedHashMap<UUID, TargetRecord> targets = new LinkedHashMap<>();

    public static SovereignBladeTrialSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                SovereignBladeTrialSavedData::load,
                SovereignBladeTrialSavedData::new,
                DATA_NAME);
    }

    public TargetRecord get(UUID targetId) {
        return targetId == null ? null : targets.get(targetId);
    }

    public TargetRecord getOrCreate(Entity target, long gameTime) {
        if (target == null) return null;
        TargetRecord current = targets.get(target.getUUID());
        if (current != null) return current;

        // Capacity pressure may evict only non-terminal ACTIVE history. A committed
        // tombstone is never discarded to make room for a later target, otherwise a
        // repeated same-UUID reintroduction could escape the sword's own authority.
        trimForInsertion();
        if (targets.size() >= MAX_TARGETS) return null;

        TargetRecord created = new TargetRecord(
                target.getUUID(), target.getId(), target.getType().toString(),
                target.level().dimension().location().toString(), safeName(target.getName().getString()),
                target.getX(), target.getY(), target.getZ(), DEFAULT_MAX_HP, DEFAULT_MAX_HP,
                ACTIVE, 0L, 0, 0L, null, gameTime);
        targets.put(target.getUUID(), created);
        setDirty();
        return created;
    }

    public List<TargetRecord> dueRecords(long gameTime) {
        return dueRecords(gameTime, Integer.MAX_VALUE);
    }

    /** Bounded due work; legacy REMOVAL_UNCONFIRMED records are retried, never abandoned. */
    public List<TargetRecord> dueRecords(long gameTime, int limit) {
        List<TargetRecord> due = new ArrayList<>(Math.max(0, Math.min(limit, 128)));
        if (limit <= 0) return due;
        for (TargetRecord target : targets.values()) {
            boolean pending = target.status == ERASING || target.status == REMOVAL_PENDING
                    || target.status == REMOVAL_UNCONFIRMED;
            if (pending && target.eraseAtTick <= gameTime) {
                due.add(target);
                if (due.size() >= limit) break;
            }
        }
        return due;
    }

    public void changed() {
        setDirty();
    }

    public int size() {
        return targets.size();
    }

    private void trimForInsertion() {
        while (targets.size() >= MAX_TARGETS) {
            boolean removed = false;
            Iterator<Map.Entry<UUID, TargetRecord>> iterator = targets.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<UUID, TargetRecord> entry = iterator.next();
                if (entry.getValue().status == ACTIVE) {
                    iterator.remove();
                    removed = true;
                    setDirty();
                    break;
                }
            }
            if (!removed) return; // Fail closed: never evict a terminal tombstone.
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag rows = new ListTag();
        for (TargetRecord target : targets.values()) rows.add(target.save());
        tag.put("targets", rows);
        tag.putInt("schema", 2);
        return tag;
    }

    private static String safeName(String name) {
        if (name == null) return "";
        return name.length() > MAX_DISPLAY_NAME_CHARS ? name.substring(0, MAX_DISPLAY_NAME_CHARS) : name;
    }

    private static SovereignBladeTrialSavedData load(CompoundTag tag) {
        SovereignBladeTrialSavedData data = new SovereignBladeTrialSavedData();
        ListTag rows = tag.getList("targets", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size() && data.targets.size() < MAX_TARGETS; i++) {
            try {
                TargetRecord record = TargetRecord.load(rows.getCompound(i));
                if (record != null) data.targets.put(record.targetId, record);
            } catch (RuntimeException ignored) {
                // Keep other valid records if one stale/corrupt row cannot be decoded.
            }
        }
        return data;
    }

    public static final class TargetRecord {
        private final UUID targetId;
        private int entityId;
        private String entityType;
        private String dimension;
        private String displayName;
        private double x;
        private double y;
        private double z;
        private double maxHp;
        private double hp;
        private int status;
        private long eraseAtTick;
        private int removalAttempts;
        private long totalHits;
        private UUID lastOwner;
        private UUID lastAttackId;
        private long lastHitTick;
        private final List<HitRecord> history = new ArrayList<>();

        private TargetRecord(UUID targetId, int entityId, String entityType, String dimension,
                             String displayName, double x, double y, double z,
                             double maxHp, double hp, int status, long eraseAtTick,
                             int removalAttempts, long totalHits, UUID lastOwner, long lastHitTick) {
            this.targetId = targetId;
            this.entityId = entityId;
            this.entityType = entityType;
            this.dimension = dimension;
            this.displayName = displayName;
            this.x = x;
            this.y = y;
            this.z = z;
            this.maxHp = maxHp;
            this.hp = hp;
            this.status = status;
            this.eraseAtTick = eraseAtTick;
            this.removalAttempts = removalAttempts;
            this.totalHits = totalHits;
            this.lastOwner = lastOwner;
            this.lastHitTick = lastHitTick;
        }

        public UUID targetId() { return targetId; }
        public int entityId() { return entityId; }
        public String entityType() { return entityType; }
        public String dimension() { return dimension; }
        public String displayName() { return displayName; }
        public double x() { return x; }
        public double y() { return y; }
        public double z() { return z; }
        public double maxHp() { return maxHp; }
        public double hp() { return hp; }
        public int status() { return status; }
        public long eraseAtTick() { return eraseAtTick; }
        public int removalAttempts() { return removalAttempts; }
        public UUID lastOwner() { return lastOwner; }
        public UUID lastAttackId() { return lastAttackId; }
        public long lastHitTick() { return lastHitTick; }
        public long totalHits() { return totalHits; }
        public List<HitSnapshot> history() {
            List<HitSnapshot> snapshot = new ArrayList<>(history.size());
            for (HitRecord hit : history) {
                snapshot.add(new HitSnapshot(hit.attackId(), hit.owner(), hit.damage(), hit.tick(), hit.result()));
            }
            return List.copyOf(snapshot);
        }

        public double applyInstantErasure(UUID attackId, UUID owner, Entity target, long tick, long animationTicks) {
            totalHits++;
            double applied = 0.0D;
            String result;
            if (status == ACTIVE) {
                lastOwner = owner;
                lastAttackId = attackId;
                lastHitTick = tick;
                entityId = target.getId();
                entityType = target.getType().toString();
                dimension = target.level().dimension().location().toString();
                displayName = safeName(target.getName().getString());
                x = target.getX();
                y = target.getY();
                z = target.getZ();
                applied = Math.min(hp, DEFAULT_ATTACK_DAMAGE);
                hp = Math.max(0.0D, hp - applied);
                status = ERASING;
                eraseAtTick = tick + animationTicks;
                removalAttempts = 0;
                result = "INSTANT_ERASURE_ACCEPTED";
            } else if (status == REMOVAL_UNCONFIRMED && !(target instanceof net.minecraft.world.entity.player.Player)) {
                // A later sword strike can retry the public removal boundary after an earlier
                // attempt was honestly marked unconfirmed. The blade's own HP remains at zero.
                lastOwner = owner;
                lastAttackId = attackId;
                lastHitTick = tick;
                entityId = target.getId();
                entityType = target.getType().toString();
                dimension = target.level().dimension().location().toString();
                displayName = safeName(target.getName().getString());
                x = target.getX();
                y = target.getY();
                z = target.getZ();
                status = ERASING;
                eraseAtTick = tick + animationTicks;
                removalAttempts = 0;
                result = "ERASURE_RETRY_ACCEPTED";
            } else {
                result = "ALREADY_TERMINAL";
            }
            // Every attempted strike is retained, but later strikes cannot replace the
            // owner/timer of an already-committed terminal transaction.
            addHistory(new HitRecord(attackId, owner, applied, tick, result));
            return applied;
        }

        /** Refreshes the last-known locator without changing this UUID's terminal identity. */
        public void refreshLocatedEntity(Entity currentEntity) {
            if (currentEntity == null) return;
            entityId = currentEntity.getId();
            entityType = currentEntity.getType().toString();
            dimension = currentEntity.level().dimension().location().toString();
            x = currentEntity.getX();
            y = currentEntity.getY();
            z = currentEntity.getZ();
        }

        public void beginRemovalVerification(long nextAttemptTick) {
            status = REMOVAL_PENDING;
            removalAttempts = 1;
            eraseAtTick = nextAttemptTick;
        }

        public void deferRemoval(long nextAttemptTick) {
            removalAttempts++;
            eraseAtTick = nextAttemptTick;
        }

        public void complete(int finalStatus, Entity currentEntity, long tick, String result) {
            status = finalStatus;
            if (currentEntity != null) {
                entityId = currentEntity.getId();
                x = currentEntity.getX();
                y = currentEntity.getY();
                z = currentEntity.getZ();
            }
            lastHitTick = tick;
            if (lastOwner != null) addHistory(new HitRecord(lastAttackId == null ? new UUID(0L, 0L) : lastAttackId,
                    lastOwner, 0.0D, tick, result));
        }

        private void addHistory(HitRecord hit) {
            history.add(hit);
            while (history.size() > MAX_HITS_PER_TARGET) history.remove(0);
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("target", targetId);
            tag.putInt("entityId", entityId);
            tag.putString("entityType", entityType);
            tag.putString("dimension", dimension);
            tag.putString("displayName", displayName);
            tag.putDouble("x", x);
            tag.putDouble("y", y);
            tag.putDouble("z", z);
            tag.putDouble("maxHp", maxHp);
            tag.putDouble("hp", hp);
            tag.putInt("status", status);
            tag.putLong("eraseAt", eraseAtTick);
            tag.putInt("removalAttempts", removalAttempts);
            tag.putLong("totalHits", totalHits);
            tag.putLong("lastHitTick", lastHitTick);
            if (lastOwner != null) tag.putUUID("lastOwner", lastOwner);
            if (lastAttackId != null) tag.putUUID("lastAttackId", lastAttackId);
            ListTag hits = new ListTag();
            for (HitRecord hit : history) {
                CompoundTag row = new CompoundTag();
                row.putUUID("attackId", hit.attackId());
                row.putUUID("owner", hit.owner());
                row.putDouble("damage", hit.damage());
                row.putLong("tick", hit.tick());
                row.putString("result", hit.result());
                hits.add(row);
            }
            tag.put("history", hits);
            return tag;
        }

        private static TargetRecord load(CompoundTag tag) {
            if (!tag.hasUUID("target")) return null;
            UUID targetId = tag.getUUID("target");
            double maxHp = finitePositive(tag.getDouble("maxHp"), DEFAULT_MAX_HP);
            double hp = finiteNonNegative(tag.getDouble("hp"), maxHp);
            int status = tag.getInt("status");
            if (status < ACTIVE || status > REMOVAL_UNCONFIRMED) status = ACTIVE;
            TargetRecord record = new TargetRecord(targetId,
                    tag.getInt("entityId"), tag.getString("entityType"), tag.getString("dimension"),
                    tag.getString("displayName"), tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z"),
                    maxHp, Math.min(maxHp, hp), status, Math.max(0L, tag.getLong("eraseAt")),
                    Math.max(0, tag.getInt("removalAttempts")), Math.max(0L, tag.getLong("totalHits")),
                    tag.hasUUID("lastOwner") ? tag.getUUID("lastOwner") : null,
                    Math.max(0L, tag.getLong("lastHitTick")));
            if (record.status == ACTIVE && record.hp <= 0.0D) record.status = REMOVAL_UNCONFIRMED;
            record.lastAttackId = tag.hasUUID("lastAttackId") ? tag.getUUID("lastAttackId") : null;
            ListTag hits = tag.getList("history", Tag.TAG_COMPOUND);
            for (int i = Math.max(0, hits.size() - MAX_HITS_PER_TARGET); i < hits.size(); i++) {
                CompoundTag row = hits.getCompound(i);
                if (!row.hasUUID("owner")) continue;
                record.history.add(new HitRecord(row.hasUUID("attackId") ? row.getUUID("attackId") : new UUID(0L, 0L),
                        row.getUUID("owner"),
                        finiteNonNegative(row.getDouble("damage"), 0.0D),
                        Math.max(0L, row.getLong("tick")), row.getString("result")));
            }
            return record;
        }

        private static double finitePositive(double value, double fallback) {
            return Double.isFinite(value) && value > 0.0D ? value : fallback;
        }

        private static double finiteNonNegative(double value, double fallback) {
            return Double.isFinite(value) && value >= 0.0D ? value : fallback;
        }
    }

    public record HitSnapshot(UUID attackId, UUID owner, double damage, long tick, String result) {}

    private record HitRecord(UUID attackId, UUID owner, double damage, long tick, String result) {}
}
