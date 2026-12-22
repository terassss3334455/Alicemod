package net.teramods.alicemod.sovereign.bridge;

import net.minecraft.server.MinecraftServer;
import net.teramods.alicemod.sovereign.PrincessPresenceSavedData;
import net.teramods.alicemod.sovereign.actor.SovereignActorRuntime;
import net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger;
import net.teramods.alicemod.uecs.persistence.UecsJournalSavedData;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Bounded, read-only health observer for the logical Princess, Actor mirror, World Bridge and persistence. */
public final class AliceResilienceManager {
    private static long lastAuditTick = Long.MIN_VALUE;
    private static long lastRuntimeClock = -1L;
    private static long lastPersistenceGeneration = -1L;
    private static long lastStateVersion = -1L;
    private static UUID lastActorId;
    private static String health = "UNKNOWN";
    private static String detail = "not-observed";
    private static long audits;
    private static long mismatches;

    private AliceResilienceManager() { }

    public static synchronized void observe(MinecraftServer server, PrincessPresenceSavedData actor,
                                             SovereignActorRuntime runtime) {
        if (server == null || actor == null || runtime == null || !server.isSameThread()) return;
        long tick = server.getTickCount();
        if (lastAuditTick != Long.MIN_VALUE && tick - lastAuditTick < 20L) return;
        lastAuditTick = tick;
        audits++;
        try {
        ArrayList<String> issues = new ArrayList<>();
        if (!runtime.isRunning()) issues.add("ACTOR_RUNTIME_STOPPED");
        if (!runtime.isInlineMode()) issues.add("ACTOR_RUNTIME_NOT_SERVER_INLINE");
        if (!runtime.lastFailure().isBlank()) issues.add("ACTOR_RUNTIME_FAILURE=" + clean(runtime.lastFailure()));

        SovereignActorRuntime.Snapshot snapshot = runtime.snapshot();
        if (actor.isPresent() && actor.actorId() != null) {
            if (snapshot == null) issues.add("ACTOR_MIRROR_MISSING");
            else {
                if (!actor.actorId().equals(snapshot.id())) issues.add("UUID_MISMATCH:saveddata-vs-actor-store");
                if (snapshot.presence() != SovereignActorRuntime.Presence.PRESENT) issues.add("PRESENCE_MISMATCH:actor-store-suspended");
                if (!actor.dimension().equals(snapshot.dimension())) issues.add("DIMENSION_MISMATCH");
                if (snapshot.worldTick() != actor.logicalTick()) issues.add("ACTOR_STORE_TICK_MISMATCH:saved="
                        + actor.logicalTick() + ",store=" + snapshot.worldTick());
            }
        } else if (snapshot != null && snapshot.presence() == SovereignActorRuntime.Presence.PRESENT) {
            issues.add("STALE_PRESENT_ACTOR_MIRROR");
        }

        if (!SovereignAegisLedger.isOpen()) issues.add("PERSISTENCE_LEDGER_UNAVAILABLE:" + clean(SovereignAegisLedger.lastFailure()));
        else if (!SovereignAegisLedger.isSynchronized()) issues.add("PERSISTENCE_LEDGER_DEGRADED:" + clean(SovereignAegisLedger.status()));

        UecsJournalSavedData journal = UecsJournalSavedData.get(server);
        if (journal == null) issues.add("WORLD_JOURNAL_UNAVAILABLE");
        else if (journal.activeWorldOperationCountPublic() > 0) issues.add("WORLD_OPERATIONS_PENDING=" + journal.activeWorldOperationCountPublic());

        lastActorId = actor.actorId();
        lastRuntimeClock = runtime.runtimeClock();
        lastPersistenceGeneration = runtime.persistenceGeneration();
        lastStateVersion = actor.stateVersion();
        if (issues.isEmpty()) {
            health = "HEALTHY";
            detail = "logical SavedData, Actor mirror and AEGIS dual-store availability checks passed";
        } else {
            health = "DEGRADED";
            detail = String.join(",", issues);
            mismatches++;
        }
        if (journal != null && actor.actorId() != null) {
            String record = actor.actorId() + "|" + health + "|" + tick + "|" + actor.stateVersion()
                    + "|" + (snapshot == null ? "missing" : snapshot.id()) + "|" + clean(detail);
            journal.recordEntityState(actor.actorId(), record);
        }
        } catch (Throwable observerFailure) {
            if (observerFailure instanceof VirtualMachineError error) throw error;
            if (observerFailure instanceof ThreadDeath death) throw death;
            health = "DEGRADED";
            detail = "HEALTH_OBSERVER_FAILURE=" + clean(observerFailure.getClass().getSimpleName()
                    + ":" + String.valueOf(observerFailure.getMessage()));
            mismatches++;
        }
    }

    public static synchronized List<String> statusLines() {
        ArrayList<String> lines = new ArrayList<>();
        lines.add("Princess resilience=" + health + " — " + detail);
        lines.add("Actor mirror: id=" + (lastActorId == null ? "none" : lastActorId)
                + ", runtimeClock=" + lastRuntimeClock + ", storeGeneration=" + lastPersistenceGeneration
                + ", stateVersion=" + lastStateVersion);
        lines.add("Resilience audits=" + audits + ", degradedAudits=" + mismatches);
        lines.add(AliceWorldBridge.statusLine());
        lines.add(net.teramods.alicemod.sovereign.NamelessPlayerErasureService.statusLine());
        lines.add(net.teramods.alicemod.sovereign.SovereignAegisGaugeService.statusLine());
        lines.add(net.teramods.alicemod.sovereign.SovereignDamageSystem.deliveryStatusLine());
        return List.copyOf(lines);
    }

    public static synchronized void reset() {
        lastAuditTick = Long.MIN_VALUE;
        lastRuntimeClock = -1L;
        lastPersistenceGeneration = -1L;
        lastStateVersion = -1L;
        lastActorId = null;
        health = "UNKNOWN";
        detail = "server-stopped";
    }

    private static String clean(String value) {
        if (value == null) return "unknown";
        String result = value.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
        return result.length() > 180 ? result.substring(0, 180) : result;
    }
}
