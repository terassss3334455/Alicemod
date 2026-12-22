package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.uecs.persistence.UecsJournalSavedData;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Event-driven exact-instance/UUID lifecycle ledger for entities outside independent
 * subsystem-owned domains. Trial Blade tombstones are deliberately excluded.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignEntityStateRegistry {
    public enum Status { ALIVE, DEATH_PENDING, DEAD, ERASURE_PENDING, ERASED, RECOVERY_PENDING, ERROR }
    private static final int MAX_TRACKED = 8192;
    private static final Map<UUID, Entry> TRACKED = new LinkedHashMap<>();
    private static final AtomicLong ANOMALIES = new AtomicLong();

    private static final class Entry {
        final WeakReference<Entity> instance;
        final int entityId;
        final String type;
        final String dimension;
        final long version;
        final long tick;
        final Status status;
        final String reason;

        Entry(Entity entity, ServerLevel level, long version, Status status, String reason) {
            this.instance = new WeakReference<>(entity);
            this.entityId = entity.getId();
            this.type = safe(entity.getType().toString(), 128);
            this.dimension = safe(level.dimension().location().toString(), 128);
            this.version = version;
            this.tick = level.getGameTime();
            this.status = status;
            this.reason = safe(reason, 256);
        }
    }

    private SovereignEntityStateRegistry() { }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event == null || event.getEntity() == null || event.isCanceled()
                || !(event.getLevel() instanceof ServerLevel level)) return;
        Entity entity = event.getEntity();
        if (SovereignBladeTrialService.isManagedBySword(entity)) return;
        if (level.getServer() == null || !level.getServer().isSameThread()) return;
        synchronized (TRACKED) {
            Entry previous = TRACKED.get(entity.getUUID());
            Entity previousInstance = previous == null ? null : previous.instance.get();
            if (previousInstance != null && previousInstance != entity && !previousInstance.isRemoved()) {
                ANOMALIES.incrementAndGet();
                long nextVersion = previous.version + 1L;
                put(level, entity, Status.ERROR, "same-uuid-while-previous-exact-instance-still-live", nextVersion);
                persist(level, entity, Status.ERROR, nextVersion,
                        "same-uuid-while-previous-exact-instance-still-live", null);
                return;
            }
        }

        String persisted = null;
        try {
            UecsJournalSavedData data = UecsJournalSavedData.get(level.getServer());
            if (data != null) persisted = data.latestEntityState(entity.getUUID());
        } catch (Throwable ignored) { }
        Status persistedStatus = parsePersistedStatus(persisted);
        if (persistedStatus == Status.DEAD || persistedStatus == Status.ERASED) {
            ANOMALIES.incrementAndGet();
            // Keep the last persisted terminal tombstone intact. The common life authority
            // reads it during the same join event and schedules a public removal retry; the
            // in-memory diagnostic state must not overwrite DEAD/ERASED with RECOVERY_PENDING.
            synchronized (TRACKED) {
                long previousVersion = readPersistedVersion(level, entity.getUUID());
                put(level, entity, Status.RECOVERY_PENDING,
                        "terminal-uuid-rejoined-observed-and-routed-to-common-life-authority", previousVersion + 1L);
            }
        } else if (persistedStatus == Status.DEATH_PENDING || persistedStatus == Status.ERASURE_PENDING) {
            // Pending terminal states survive chunk unload/dimension transfer and are restored
            // by the common life authority. Do not overwrite them with a fresh ALIVE record.
            synchronized (TRACKED) {
                long previousVersion = readPersistedVersion(level, entity.getUUID());
                put(level, entity, persistedStatus,
                        "pending-common-life-state-restored-on-join", previousVersion + 1L);
            }
        } else {
            mark(level, entity, Status.ALIVE, "join-event-passed", null);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event == null || event.getEntity() == null
                || SovereignBladeTrialService.isManagedBySword(event.getEntity())
                || !(event.getEntity().level() instanceof ServerLevel level) || level.getServer() == null
                || !level.getServer().isSameThread()) return;
        SovereignEntityLifeService.LifeState commonState = SovereignEntityLifeService.getState(event.getEntity());
        boolean commonDeathAlreadyCommitted = commonState == SovereignEntityLifeService.LifeState.DEATH_PENDING
                || commonState == SovereignEntityLifeService.LifeState.DEAD
                || commonState == SovereignEntityLifeService.LifeState.ERASURE_PENDING
                || commonState == SovereignEntityLifeService.LifeState.ERASED;
        if (event.isCanceled()
                && commonState == SovereignEntityLifeService.LifeState.DEATH_PENDING) {
            // LivingDeathEvent#getEntity() is already typed as LivingEntity in Forge 1.20.1.
            LivingEntity living = event.getEntity();
            SovereignEntityLifeService.restoreCancelledPlayerDeath(living);
            commonState = SovereignEntityLifeService.getState(living);
        }
        boolean cancelledBeforeCommit = event.isCanceled() && !commonDeathAlreadyCommitted;
        Status observed = event.isCanceled() && !commonDeathAlreadyCommitted
                ? Status.ALIVE
                : (event.isCanceled() && event.getEntity() instanceof net.minecraft.world.entity.player.Player
                    && commonState == SovereignEntityLifeService.LifeState.ALIVE ? Status.ALIVE : Status.DEATH_PENDING);
        mark(level, event.getEntity(), observed,
                cancelledBeforeCommit ? "death-event-cancelled-before-common-commit"
                        : (event.isCanceled() ? "player-death-cancelled-and-common-life-restored"
                        : "death-event-observed-by-common-life-ledger"), null);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event == null || event.getEntity() == null
                || !(event.getEntity().level() instanceof ServerLevel level) || level.getServer() == null
                || !level.getServer().isSameThread()) return;
        Entity entity = event.getEntity();
        if (SovereignBladeTrialService.isManagedBySword(entity)) return;
        RemovalReason reason = entity.getRemovalReason();
        if (reason == RemovalReason.KILLED) mark(level, entity, Status.DEAD, "vanilla-removal-reason-killed", null);
        else if (reason == RemovalReason.DISCARDED) mark(level, entity, Status.ERASED, "vanilla-removal-reason-discarded", null);
        // UNLOADED / CHANGED_DIMENSION / null are not terminal outcomes.
    }

    public static void mark(ServerLevel level, Entity entity, Status status, String reason, UUID attackId) {
        if (level == null || entity == null || status == null || SovereignBladeTrialService.isManagedBySword(entity)
                || level.getServer() == null
                || !level.getServer().isSameThread()) return;
        synchronized (TRACKED) {
            Entry current = TRACKED.get(entity.getUUID());
            Entity oldInstance = current == null ? null : current.instance.get();
            if (current != null && oldInstance == entity && current.status == status
                    && current.dimension.equals(level.dimension().location().toString())) return;
            long previousVersion = current == null ? readPersistedVersion(level, entity.getUUID()) : current.version;
            long version = previousVersion + 1L;
            put(level, entity, status, reason, version);
        }
        persist(level, entity, status, versionOf(entity.getUUID()), reason, attackId);
    }


    private static Status parsePersistedStatus(String persisted) {
        if (persisted == null) return null;
        String[] fields = persisted.split("\\|", 4);
        if (fields.length < 2) return null;
        try { return Status.valueOf(fields[1]); }
        catch (IllegalArgumentException ignored) { return null; }
    }

    private static long readPersistedVersion(ServerLevel level, UUID entityId) {
        try {
            UecsJournalSavedData data = UecsJournalSavedData.get(level.getServer());
            String line = data == null ? null : data.latestEntityState(entityId);
            if (line == null) return 0L;
            String[] fields = line.split("\\|", 4);
            if (fields.length < 3) return 0L;
            return Math.max(0L, Long.parseLong(fields[2]));
        } catch (Throwable ignored) { return 0L; }
    }

    private static void persist(ServerLevel level, Entity entity, Status status, long version,
                                String reason, UUID attackId) {
        try {
            UecsJournalSavedData data = UecsJournalSavedData.get(level.getServer());
            if (data != null) {
                String line = entity.getUUID() + "|" + status.name() + "|" + version
                        + "|" + level.getGameTime() + "|" + level.dimension().location()
                        + "|" + entity.getType() + "|" + safe(reason, 256)
                        + "|" + (attackId == null ? "-" : attackId);
                data.recordEntityState(entity.getUUID(), line);
            }
        } catch (Throwable ignored) { }
    }

    private static void put(ServerLevel level, Entity entity, Status status, String reason, long version) {
        TRACKED.put(entity.getUUID(), new Entry(entity, level, version, status, reason));
        while (TRACKED.size() > MAX_TRACKED) {
            UUID first = TRACKED.keySet().iterator().next();
            TRACKED.remove(first);
        }
    }

    private static long versionOf(UUID entityId) {
        synchronized (TRACKED) {
            Entry entry = TRACKED.get(entityId);
            return entry == null ? 0L : entry.version;
        }
    }

    public static long versionOf(ServerLevel level, Entity entity) {
        if (level == null || entity == null) return 0L;
        synchronized (TRACKED) {
            Entry entry = TRACKED.get(entity.getUUID());
            return entry != null && entry.instance.get() == entity
                    && entry.dimension.equals(level.dimension().location().toString()) ? entry.version : 0L;
        }
    }

    public static String statusLine() {
        int tracked;
        long errorCount;
        synchronized (TRACKED) {
            tracked = TRACKED.size();
            errorCount = TRACKED.values().stream().filter(entry -> entry.status == Status.ERROR
                    || entry.status == Status.RECOVERY_PENDING).count();
        }
        return "Entity lifecycle ledger: tracked=" + tracked + " | anomalies=" + ANOMALIES.get()
                + " | recoveryOrError=" + errorCount;
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        synchronized (TRACKED) { TRACKED.clear(); }
    }

    private static String safe(String value, int max) {
        if (value == null) return "unknown";
        String normalized = value.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
        return normalized.length() > max ? normalized.substring(0, max) : normalized;
    }
}
