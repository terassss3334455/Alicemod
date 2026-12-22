package net.teramods.alicemod.sovereign;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.uecs.UecsEntityIntegrity;
import net.teramods.alicemod.sovereign.runtime.SovereignRuntimeWorldService;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Live, batched world-entity removal used by the Sovereign blade's world mode.
 * It removes currently loaded non-player Entity instances over multiple server ticks.
 * It does not access, truncate, or delete the world's entities/region files.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignWorldEntityErasureService {
    private static final int MAX_SNAPSHOT_ENTITIES = 100_000;
    private static final int MAX_REMOVALS_PER_TICK = 96;
    private static final Map<MinecraftServer, Task> TASKS = Collections.synchronizedMap(new WeakHashMap<>());

    private SovereignWorldEntityErasureService() { }

    private record Target(ServerLevel level, Entity entity, int entityId, java.util.UUID uuid) { }

    private static final class Task {
        private final ArrayDeque<Target> pending;
        private final int queued;
        private final boolean snapshotCapped;
        private final java.util.UUID actorId;
        private int processed;
        private int removed;
        private int waitingForDetach;
        private int skipped;
        private final Set<ServerLevel> affectedLevels = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<Entity> awaitingDetach = Collections.newSetFromMap(new IdentityHashMap<>());
        private boolean completionDispatched;

        private Task(List<Target> targets, boolean snapshotCapped, java.util.UUID actorId) {
            this.pending = new ArrayDeque<>(targets);
            this.queued = targets.size();
            this.snapshotCapped = snapshotCapped;
            this.actorId = actorId;
        }
    }

    /** Starts the sweep, or returns the remaining count when a sweep is already active. */
    public static int begin(MinecraftServer server, Entity initiator) {
        if (server == null || !server.isSameThread()) return 0;
        // The Princess presence bar is a static Actor bar rather than an Entity-owned
        // field, so the world-wide erasure path removes it explicitly as well.
        SovereignBossBarLifecycle.removeBossBar(NamelessPrincessAuthority.princessBossBarForErasure());
        synchronized (TASKS) {
            Task existing = TASKS.get(server);
            if (existing != null) return Math.max(0, existing.pending.size());

            List<Target> snapshot = new ArrayList<>();
            Set<Entity> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            boolean snapshotCapped = false;
            // Select from AliceMOD's immutable Runtime World snapshot first. No Entity references
            // are stored in that world; exact live objects are resolved only for this server-thread
            // operation. If the snapshot runtime is unavailable, its API returns the original scan.
            SovereignRuntimeWorldService.captureNow(server);
            for (Entity entity : SovereignRuntimeWorldService.allLoadedEntities(server, initiator)) {
                if (entity == null || entity == initiator || entity instanceof Player
                        || !(entity.level() instanceof ServerLevel level)
                        || NamelessAegisProtection.isDeathProtected(entity) || !seen.add(entity)) continue;
                boolean exactIndexed = level.getEntity(entity.getId()) == entity
                        || level.getEntity(entity.getUUID()) == entity;
                if (entity.isRemoved() && (!UecsEntityIntegrity.isTerminalRemovalFlagged(entity) || !exactIndexed)) continue;
                snapshot.add(new Target(level, entity, entity.getId(), entity.getUUID()));
                if (snapshot.size() >= MAX_SNAPSHOT_ENTITIES) { snapshotCapped = true; break; }
            }
            if (snapshot.isEmpty()) return 0;
            TASKS.put(server, new Task(snapshot, snapshotCapped, initiator == null ? null : initiator.getUUID()));
            AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_ERASURE] queued={} snapshotCapReached={} maxPerTick={} "+
                            "scope=loaded-entities-only; player-data-and-world-files-untouched",
                    snapshot.size(), snapshotCapped, MAX_REMOVALS_PER_TICK);
            return snapshot.size();
        }
    }

    public static boolean isRunning(MinecraftServer server) {
        if (server == null) return false;
        synchronized (TASKS) { return TASKS.containsKey(server); }
    }

    /** Prevents an individual retry exhaustion from restarting the world before this full sweep settles. */
    public static boolean ownsTarget(MinecraftServer server, Entity target) {
        if (server == null || target == null) return false;
        synchronized (TASKS) {
            Task task = TASKS.get(server);
            return task != null && task.awaitingDetach.contains(target);
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event == null || event.phase != TickEvent.Phase.END || event.getServer() == null) return;
        MinecraftServer server = event.getServer();
        Task task;
        synchronized (TASKS) { task = TASKS.get(server); }
        if (task == null) return;

        int budget = MAX_REMOVALS_PER_TICK;
        while (budget-- > 0) {
            Target target;
            synchronized (TASKS) {
                if (TASKS.get(server) != task) return;
                target = task.pending.pollFirst();
            }
            if (target == null) break;
            task.processed++;
            Entity entity = target.entity();
            ServerLevel level = target.level();
            if (entity == null || level == null || level.getServer() != server
                    || entity.getId() != target.entityId() || !target.uuid().equals(entity.getUUID())
                    || NamelessAegisProtection.isDeathProtected(entity)
                    || (level.getEntity(target.entityId()) != entity && level.getEntity(target.uuid()) != entity)) {
                task.skipped++;
                continue;
            }

            try {
                // The shared DISCARD mode deliberately avoids hurt()/die()/loot/XP paths.
                // Pending index detachment continues in SovereignErasureService after this batch ends.
                if (SovereignErasureService.eraseLoadedEntity(entity, task.actorId)) {
                    task.removed++;
                    task.affectedLevels.add(level);
                } else if (SovereignErasureService.isPending(entity)) {
                    task.waitingForDetach++;
                    task.affectedLevels.add(level);
                }
                else task.skipped++;
                if (SovereignErasureService.isPending(entity)) task.awaitingDetach.add(entity);
            } catch (Throwable failure) {
                task.skipped++;
                AliceMOD.LOGGER.debug("[SOVEREIGN_WORLD_ERASURE] removal queue failed for {}: {}",
                        target.uuid(), failure.toString());
            }
        }

        if (task.pending.isEmpty() && !task.completionDispatched) {
            // A terminal flag is the commit point for this sweep. Any remaining
            // EntityLookup/UUID index debt is precisely what the same-save world rebuild
            // repairs, so do not wait for the old graph's bounded detach retries to expire.
            task.awaitingDetach.removeIf(entity -> !SovereignErasureService.isPending(entity)
                    || UecsEntityIntegrity.isTerminalRemovalFlagged(entity));
            if (!task.awaitingDetach.isEmpty()) return;

            task.completionDispatched = true;
            synchronized (TASKS) { TASKS.remove(server, task); }
            // The blade-specific maintenance screen is requested only after every captured
            // target has reached terminal state or has left the tracked removal queue.
            for (ServerLevel affected : task.affectedLevels) {
                SovereignWorldReentryService.request(affected,
                        SovereignReentryPresentation.SOVEREIGN_BLADE, task.actorId,
                        "sovereign-blade-world-sweep-complete");
            }
            AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_ERASURE] finished queued={} confirmed={} awaitingIndexDetach={} skipped={} "+
                            "processed={} snapshotCapReached={} scope=loaded-non-player-entities-only",
                    task.queued, task.removed, task.waitingForDetach, task.skipped, task.processed, task.snapshotCapped);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (event == null || event.getServer() == null) return;
        synchronized (TASKS) { TASKS.remove(event.getServer()); }
    }
}
