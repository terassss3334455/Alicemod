package net.teramods.alicemod.uecs;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.sovereign.SovereignCrossModDiagnostics;
import net.teramods.alicemod.sovereign.SovereignErasureService;
import net.teramods.alicemod.uecs.adapter.BlockEntityPresenceAdapter;
import net.teramods.alicemod.uecs.adapter.EntityPresenceAdapter;
import net.teramods.alicemod.uecs.adapter.SovereignBladeAction;
import net.teramods.alicemod.uecs.adapter.SovereignBladePresenceAdapter;
import net.teramods.alicemod.uecs.analysis.UecsStaticJarScanner;
import net.teramods.alicemod.uecs.analysis.UecsStaticScanSnapshot;
import net.teramods.alicemod.uecs.persistence.UecsJournalSavedData;
import net.teramods.alicemod.uecs.persistence.UecsSessionMarker;
import net.teramods.alicemod.uecs.model.*;

import java.lang.management.ClassLoadingMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.lang.management.ThreadMXBean;
import java.util.EnumSet;
import java.util.ArrayList;
import java.util.List;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CompletableFuture;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/**
 * UECS integrated observational/control-policy facade. This is deliberately observation-only: it does not remove,
 * suspend, restore, or transform third-party objects. Existing dedicated defenses
 * remain their own authorities and do not call into UECS for correctness.
 */
public final class UECS {
    private static final PresenceGraph GRAPH = new PresenceGraph();
    private static final PresenceAdapterRegistry ADAPTERS = new PresenceAdapterRegistry();
    private static final AtomicBoolean BOOTSTRAPPED = new AtomicBoolean();
    private static volatile UecsRuntimeSnapshot runtimeSnapshot = new UecsRuntimeSnapshot(
            0L, -1, -1L, -1L, -1, -1, -1, -1L, -1L, -1L, -1L, -1L);
    private static volatile long lastMetricTick = Long.MIN_VALUE;
    private static volatile MinecraftServer lastServer;
    private static volatile UUID currentPrincessActor;
    private static final AtomicBoolean FAILURE_WARNING_LOGGED = new AtomicBoolean();
    private static final AtomicBoolean STATIC_SCAN_RUNNING = new AtomicBoolean();
    private static final AtomicBoolean FULL_REPORT_AFTER_SCAN = new AtomicBoolean();
    private static volatile UecsStaticScanSnapshot staticScanSnapshot;
    private static volatile long lastJournalTick = Long.MIN_VALUE;
    private static final ConcurrentHashMap<String, Long> NETWORK_SAMPLE_TICKS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> HUD_SAMPLE_TICKS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> RENDER_SAMPLE_TICKS = new ConcurrentHashMap<>();
    private static volatile String bossBarState = "unknown";
    private static volatile long bossBarObservationTick = Long.MIN_VALUE;

    private UECS() { }

    public static void bootstrap() {
        // UECS is observational only. Do not allocate adapters/graphs or register
        // expected-task telemetry unless the user explicitly opted in via config.
        if (!UecsConfig.ENABLED.get()) return;
        if (!BOOTSTRAPPED.compareAndSet(false, true)) return;
        try {
            ADAPTERS.register(new EntityPresenceAdapter());
            ADAPTERS.register(new BlockEntityPresenceAdapter());
            ADAPTERS.register(new SovereignBladePresenceAdapter());
            UecsRuntimeIntegrity.expectTask("uecs:server-tick-monitor", UECS.class.getName());
            UecsRuntimeIntegrity.expectTask("nameless-princess-authority", "net.teramods.alicemod.sovereign.NamelessPrincessAuthority");
            UecsRuntimeIntegrity.expectTask("nameless-aegis-watchdog", "net.teramods.alicemod.sovereign.NamelessAegisProtection");
            UecsRuntimeIntegrity.expectTask("mixin:nameless-princess-server-tick-redirect",
                    "net.teramods.alicemod.mixin.NamelessPrincessServerTickMixin");
            GRAPH.configureLimits(UecsConfig.MAX_RECORDS.get(), 16384, UecsConfig.HISTORY_LIMIT.get());
            observeSubsystem("manager:nameless-princess-authority",
                    "net.teramods.alicemod.sovereign.NamelessPrincessAuthority", "unknown", 0L, "known authoritative Actor manager");
            observeSubsystem("manager:nameless-aegis-protection",
                    "net.teramods.alicemod.sovereign.NamelessAegisProtection", "unknown", 0L, "known dedicated protection manager");
            observeSubsystem("network:alicemod-main-channel",
                    "net.teramods.alicemod.network.NetworkHandler", "unknown", 0L, "SimpleChannel registration");
            observeSubsystem("persistence:princess-presence-saved-data",
                    "net.teramods.alicemod.sovereign.PrincessPresenceSavedData", "unknown", 0L, "canonical Princess Actor store");
            observeSubsystem("runtime:sovereign-actor-runtime",
                    "net.teramods.alicemod.sovereign.actor.SovereignActorRuntime", "unknown", 0L, "independent inline Actor clock");
            observeSubsystem("manager:sovereign-digital-erasure",
                    "net.teramods.alicemod.sovereign.SovereignDigitalErasureService", "unknown", 0L,
                    "server-authoritative exact-target digital erasure lifecycle");
            observeSubsystem("manager:sovereign-erasure",
                    "net.teramods.alicemod.sovereign.SovereignErasureService", "unknown", 0L,
                    "existing dedicated erasure authority and retry handling");
            observeSubsystem("manager:nameless-world-end-controller",
                    "net.teramods.alicemod.sovereign.NamelessWorldEndController", "unknown", 0L,
                    "world-ending environment event controller");
            observeSubsystem("manager:crossmod-diagnostics",
                    "net.teramods.alicemod.sovereign.SovereignCrossModDiagnostics", "unknown", 0L,
                    "existing external gate diagnostics; observations only");
            observeSubsystem("persistence:alice-server-data",
                    "net.teramods.alicemod.data.AliceServerData", "unknown", 0L,
                    "existing Alice grave and active-Alice SavedData authority");
            AliceMOD.LOGGER.info("UECS integrated bootstrap: {} adapters, observation-first policy, destructive control disabled",
                    ADAPTERS.adapters().size());
        } catch (Throwable failure) {
            BOOTSTRAPPED.set(false);
            warnFailOpen("bootstrap", failure);
        }
    }

    public static boolean isEnabled() {
        try { return BOOTSTRAPPED.get() && UecsConfig.ENABLED.get(); }
        catch (Throwable failure) { warnFailOpen("enabled-config read", failure); return false; }
    }

    public static PresenceGraph graph() { return GRAPH; }
    public static PresenceAdapterRegistry adapters() { return ADAPTERS; }
    public static UecsRuntimeSnapshot runtimeSnapshot() { return runtimeSnapshot; }

    /** Begins a durable process-session marker; this is diagnostic metadata, not gameplay state. */
    public static void onServerStarting(MinecraftServer server) {
        if (server == null || !isEnabled()) return;
        try {
            lastServer = server;
            UecsRuntimeIntegrity.resetForNewServerSession();
            UecsRuntimeIntegrity.expectTask("uecs:server-tick-monitor", UECS.class.getName());
            UecsRuntimeIntegrity.expectTask("nameless-princess-authority", "net.teramods.alicemod.sovereign.NamelessPrincessAuthority");
            UecsRuntimeIntegrity.expectTask("nameless-aegis-watchdog", "net.teramods.alicemod.sovereign.NamelessAegisProtection");
            UecsRuntimeIntegrity.expectTask("mixin:nameless-princess-server-tick-redirect",
                    "net.teramods.alicemod.mixin.NamelessPrincessServerTickMixin");
            UecsRuntimeIntegrity.expectTask("uecs:server-lifecycle", UECS.class.getName());
            UecsSessionMarker.Snapshot session = UecsSessionMarker.beginSession();
            appendActionAudit(session.previousUnclean() ? "UNCLEAN_RESTART_DETECTED" : "SESSION_STARTED",
                    "UECS", "uncleanRestartCount=" + session.uncleanRestartCount() + ", marker=" + session.state(), server.getTickCount());
            UecsRuntimeIntegrity.heartbeat("uecs:server-lifecycle", UECS.class.getName(), true, server.getTickCount());
        } catch (Throwable failure) { warnFailOpen("server session marker start", failure); }
    }

    public static void onServerStarted(MinecraftServer server) {
        if (server == null || !isEnabled()) return;
        try {
            UecsSessionMarker.markServerReady();
            appendActionAudit("SESSION_READY", "UECS", "server-started event observed", server.getTickCount());
        } catch (Throwable failure) { warnFailOpen("server ready marker", failure); }
    }

    public static void onServerStopping(MinecraftServer server) {
        if (server == null || !isEnabled()) return;
        try {
            UecsSessionMarker.markStopping(server.getTickCount());
            UecsSessionMarker.checkpoint(server.getTickCount(), "shutdown-requested");
            appendActionAudit("SESSION_STOPPING", "UECS", "clean shutdown not yet confirmed", server.getTickCount());
        } catch (Throwable failure) { warnFailOpen("server stopping marker", failure); }
    }

    /** Called only by Forge ServerStoppedEvent, after the server lifecycle completed. */
    public static void onServerStoppedCleanly(MinecraftServer server) {
        if (!isEnabled()) return;
        long tick = server == null ? 0L : server.getTickCount();
        try {
            UecsSessionMarker.finishCleanly(tick);
            appendActionAudit("SESSION_CLEAN_SHUTDOWN", "UECS", "ServerStoppedEvent observed", tick);
        } catch (Throwable failure) { warnFailOpen("clean shutdown marker", failure); }
    }

    public static List<String> executionLines(int limit) { return UecsExecutionAssurance.lines(limit); }
    public static List<String> integrityLines(long tick) {
        ArrayList<String> lines = new ArrayList<>();
        lines.add("UECS enabled=" + isEnabled() + "; task heartbeats are expected only while UECS is enabled");
        lines.add("[TASK HEARTBEATS]");
        lines.addAll(UecsRuntimeIntegrity.taskLines(tick));
        lines.add("staleTaskCount=" + UecsRuntimeIntegrity.staleTaskCount(tick));
        lines.add("[MIXIN TRANSFORM CALLBACKS]");
        lines.addAll(UecsRuntimeIntegrity.mixinLines());
        lines.add("[RUNTIME ENVIRONMENT]");
        lines.addAll(UecsRuntimeIntegrity.environmentLines());
        lines.add("[SESSION MARKER]");
        lines.addAll(UecsSessionMarker.lines());
        return List.copyOf(lines);
    }

    /** Records server-side boss-bar registration separately from client overlay rendering. */
    public static void observeBossBarRegistration(String id, int viewers, UUID actorId, long tick) {
        if (!isEnabled()) return;
        try {
            String state = safe(id) + ":viewers=" + Math.max(0, viewers) + ":actor=" + (actorId == null ? "none" : actorId);
            if (!state.equals(bossBarState) || bossBarObservationTick == Long.MIN_VALUE
                    || tick - bossBarObservationTick >= 200L) {
                bossBarState = state;
                bossBarObservationTick = tick;
                observeSubsystem("hud-server-bossbar:" + safe(id), "net.minecraft.server.level.ServerBossEvent",
                        "server", tick, state + "; registration only, client pixels verified separately");
                appendActionAudit("BOSSBAR_SERVER_STATE", safe(id), state, tick);
            }
        } catch (Throwable failure) { warnFailOpen("Boss-bar server observation", failure); }
    }

    public static void observeBossBarOverlayRendered(long tick) {
        if (!isEnabled() || !UecsConfig.CLIENT_RENDER_ADAPTER_ENABLED.get()) return;
        observeSubsystem("hud-client-bossbar-overlay", "net.minecraftforge.client.event.RenderGuiOverlayEvent",
                "client", tick, "minecraft:boss_health overlay POST callback observed; this is not GPU draw-call introspection");
    }

    public static void observeEntity(Entity entity, long serverTick) {
        if (!isEnabled() || entity == null) return;
        try { if (UecsConfig.ENTITY_ADAPTER_ENABLED.get()) ADAPTERS.observe(entity, serverTick, GRAPH); }
        catch (Throwable failure) { warnFailOpen("Entity adapter", failure); }
    }

    public static void entityLeft(Entity entity, boolean clientSide, String dimension, long tick) {
        if (!isEnabled() || entity == null) return;
        PresenceKey key = new PresenceKey(PresenceKind.ENTITY,
                (clientSide ? "client:" : "server:") + entity.getUUID());
        try { GRAPH.markEntityLeft(key, tick, "EntityLeaveLevelEvent observed in " + safe(dimension)); }
        catch (Throwable failure) { warnFailOpen("Entity leave adapter", failure); }
    }

    /** Explicit adapter entry point for block entities; chunk load events call this once per loaded BE. */
    public static void observeBlockEntity(BlockEntity blockEntity, long tick) {
        if (!isEnabled() || blockEntity == null) return;
        try { if (UecsConfig.BLOCK_ENTITY_ADAPTER_ENABLED.get()) ADAPTERS.observe(blockEntity, tick, GRAPH); }
        catch (Throwable failure) { warnFailOpen("BlockEntity adapter", failure); }
    }

    public static void blockEntityLeft(BlockEntity blockEntity, long tick) {
        if (!isEnabled() || blockEntity == null || blockEntity.getLevel() == null) return;
        try {
            var pos = blockEntity.getBlockPos();
            String side = blockEntity.getLevel().isClientSide ? "client" : "server";
            String id = side + ":" + blockEntity.getLevel().dimension().location() + ":"
                    + pos.getX() + "," + pos.getY() + "," + pos.getZ();
            GRAPH.markEntityLeft(new PresenceKey(PresenceKind.BLOCK_ENTITY, id), tick,
                    "ChunkEvent.Unload; persistence may remain in chunk NBT");
        } catch (Throwable failure) { warnFailOpen("BlockEntity leave adapter", failure); }
    }

    public static void observeNamelessPrincessActor(UUID actorId, String dimension,
                                                     double x, double y, double z, long actorTick) {
        if (!isEnabled() || !UecsConfig.PRINCESS_ADAPTER_ENABLED.get() || actorId == null) return;
        try {
        PresenceKey key = new PresenceKey(PresenceKind.CUSTOM_ACTOR, "nameless-princess:" + actorId);
        UUID previous = currentPrincessActor;
        if (previous != null && !previous.equals(actorId)) {
            PresenceKey oldKey = new PresenceKey(PresenceKind.CUSTOM_ACTOR, "nameless-princess:" + previous);
            GRAPH.setState(oldKey, PresenceState.ACTIVE, false, actorTick, "Actor identity changed");
            GRAPH.setState(oldKey, PresenceState.REMOVED, true, actorTick, "Superseded by a new Actor identity");
            GRAPH.link(oldKey, key, PresenceRelation.REGENERATED_FROM, actorTick,
                    "Actor UUID changed in authoritative SavedData");
        }
        currentPrincessActor = actorId;
        String classLoader = classLoaderName(SovereignActorMarker.class);
        GRAPH.observe(new PresenceObservation(key,
                "net.teramods.alicemod.sovereign.PrincessPresenceSavedData",
                classLoader, "alicemod", "", dimension, null, -1,
                EnumSet.of(PresenceState.CREATED, PresenceState.REGISTERED,
                        PresenceState.ACTIVE, PresenceState.PERSISTED),
                Map.of("manager", "NamelessPrincessAuthority",
                        "canonicalStore", "PrincessPresenceSavedData",
                        "runtimeStore", "SovereignActorRuntime",
                        "x", Double.toString(finite(x)), "y", Double.toString(finite(y)),
                        "z", Double.toString(finite(z))), actorTick));
        PresenceKey manager = observeSubsystem("manager:nameless-princess-authority",
                "net.teramods.alicemod.sovereign.NamelessPrincessAuthority",
                dimension, actorTick, "server Actor authority");
        GRAPH.link(key, manager, PresenceRelation.UPDATED_BY, actorTick,
                "Observed call from the existing authoritative server Actor tick");
        PresenceKey runtime = observeSubsystem("runtime:sovereign-actor-runtime",
                "net.teramods.alicemod.sovereign.actor.SovereignActorRuntime",
                dimension, actorTick, "existing canonical independent Actor snapshot");
        GRAPH.link(key, runtime, PresenceRelation.OBSERVED_WITH, actorTick,
                "Princess Actor UUID is represented in the independent runtime store");
        GRAPH.link(key, observeSubsystem("persistence:princess-presence-saved-data",
                "net.teramods.alicemod.sovereign.PrincessPresenceSavedData", dimension,
                actorTick, "canonical SavedData identity"), PresenceRelation.PERSISTED_BY,
                actorTick, "existing canonical persistence manager");
        } catch (Throwable failure) { warnFailOpen("Princess Actor adapter", failure); }
    }

    /** Compares the canonical SavedData identity with the already-running inline Actor snapshot. */
    public static void verifyNamelessPrincessActor(UUID savedActorId, String savedDimension,
                                                    UUID runtimeActorId, String runtimeDimension,
                                                    boolean runtimePresent, long tick) {
        if (!isEnabled() || !UecsConfig.PRINCESS_ADAPTER_ENABLED.get() || savedActorId == null) return;
        try {
            boolean identityMatches = savedActorId.equals(runtimeActorId);
            boolean dimensionMatches = safe(savedDimension).equals(safe(runtimeDimension));
            PresenceKey actor = new PresenceKey(PresenceKind.CUSTOM_ACTOR, "nameless-princess:" + savedActorId);
            if (!identityMatches || !dimensionMatches || !runtimePresent) {
                GRAPH.appendExternalHistory(actor, tick, "PRINCESS_STATE_MISMATCH",
                        "savedData/runtime identity=" + identityMatches + ", dimension=" + dimensionMatches
                                + ", runtimePresent=" + runtimePresent);
            }
            UUID check = UecsExecutionAssurance.request("PRINCESS_STATE_VERIFY", savedActorId.toString(),
                    runtimeActorId == null ? "missing" : runtimeActorId.toString(), tick,
                    "SavedData and independent Actor runtime compared");
            UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.STARTED, tick, "verification started");
            UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.COMPLETED, tick, "comparison completed");
            if (identityMatches && dimensionMatches && runtimePresent) {
                UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.APPLIED, tick, "consistent state observed");
                UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.VERIFIED, tick, "Princess Actor state verified");
                appendActionAudit("EXECUTION_VERIFIED", "PRINCESS", "operation=" + check + " identity/dimension/runtime consistent", tick);
            } else {
                UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.FAILED, tick, "Princess state mismatch recorded; UECS does not overwrite Actor authority");
                appendActionAudit("EXECUTION_FAILED", "PRINCESS", "operation=" + check + " mismatch recorded; source authority retained", tick);
            }
        } catch (Throwable failure) { warnFailOpen("Princess reconciliation adapter", failure); }
    }

    public static void clearNamelessPrincessActor(long tick) {
        UUID previous = currentPrincessActor;
        currentPrincessActor = null;
        if (!isEnabled() || previous == null) return;
        PresenceKey key = new PresenceKey(PresenceKind.CUSTOM_ACTOR, "nameless-princess:" + previous);
        try {
            GRAPH.setState(key, PresenceState.ACTIVE, false, tick, "Canonical SavedData no longer reports presence");
            GRAPH.setState(key, PresenceState.REMOVED, true, tick, "Actor archive/removal observed by authority");
        } catch (Throwable failure) { warnFailOpen("Princess Actor removal observation", failure); }
    }

    /** Server shutdown is a persistence boundary, not evidence that the Actor was deleted. */
    public static void onServerStopped(long tick) {
        UUID previous = currentPrincessActor;
        currentPrincessActor = null;
        if (previous != null) {
            try {
                PresenceKey key = new PresenceKey(PresenceKind.CUSTOM_ACTOR, "nameless-princess:" + previous);
                GRAPH.setState(key, PresenceState.ACTIVE, false, tick, "Minecraft server stopped");
                GRAPH.setState(key, PresenceState.PERSISTED, true, tick, "Canonical SavedData remains authoritative");
            } catch (Throwable failure) { warnFailOpen("UECS server-stop observation", failure); }
        }
        lastServer = null;
        lastMetricTick = Long.MIN_VALUE;
        lastJournalTick = Long.MIN_VALUE;
        NETWORK_SAMPLE_TICKS.clear();
        HUD_SAMPLE_TICKS.clear();
        RENDER_SAMPLE_TICKS.clear();
    }

    /** Records the existing chestplate session without changing its protection policy. */
    public static void observeAegisState(UUID playerId, String dimension,
                                         boolean wearing, boolean sessionAttuned, long tick) {
        if (!isEnabled() || !UecsConfig.AEGIS_ADAPTER_ENABLED.get() || playerId == null || (!wearing && !sessionAttuned)) return;
        try {
        PresenceKey key = new PresenceKey(PresenceKind.CUSTOM_OBJECT, "nameless-aegis-player:" + playerId);
        EnumSet<PresenceState> states = EnumSet.of(PresenceState.REGISTERED);
        boolean activeSession = wearing || sessionAttuned;
        if (activeSession) states.add(PresenceState.ACTIVE);
        GRAPH.observe(new PresenceObservation(key,
                "net.teramods.alicemod.item.NamelessAegisChestplate",
                classLoaderName(NamelessAegisMarker.class),
                "alicemod", "alicemod:nameless_aegis_chestplate", dimension,
                playerId, -1, states,
                Map.of("worn", Boolean.toString(wearing),
                        "sessionAttuned", Boolean.toString(sessionAttuned),
                        "authority", "NamelessAegisProtection"), tick));
        // PresenceGraph merges attributes/state sets on observation; explicitly remove stale ACTIVE
        // after a real session-end snapshot rather than leaving the chestplate permanently active.
        GRAPH.setState(key, PresenceState.ACTIVE, activeSession, tick,
                activeSession ? "Aegis session remains active" : "Aegis session is inactive");
        PresenceKey manager = observeSubsystem("manager:nameless-aegis-protection",
                "net.teramods.alicemod.sovereign.NamelessAegisProtection",
                dimension, tick, "existing session protection/watchdog");
        GRAPH.link(key, manager, PresenceRelation.REGISTERED_WITH, tick,
                "Existing NamelessAegisProtection session watcher");
        } catch (Throwable failure) { warnFailOpen("Aegis adapter", failure); }
    }

    /** Post-maintenance verification snapshot; it only records and never repairs or changes the player. */
    public static void verifyAegisState(net.minecraft.server.level.ServerPlayer player,
                                        boolean wearing, boolean sessionAttuned,
                                        boolean playerListRegistered, long tick) {
        if (!isEnabled() || !UecsConfig.AEGIS_ADAPTER_ENABLED.get() || player == null) return;
        try {
            boolean healthy = player.isAlive() && player.getHealth() > 0.0F && Float.isFinite(player.getHealth());
            boolean removed = player.isRemoved();
            boolean frozenClear = player.getTicksFrozen() == 0;
            boolean poseClear = player.getPose() != net.minecraft.world.entity.Pose.DYING;
            long harmfulEffectCount = player.getActiveEffects().stream()
                    .filter(effect -> effect.getEffect().getCategory() == net.minecraft.world.effect.MobEffectCategory.HARMFUL)
                    .count();
            PresenceKey key = new PresenceKey(PresenceKind.CUSTOM_OBJECT,
                    "nameless-aegis-player:" + player.getUUID());
            GRAPH.observe(new PresenceObservation(key,
                    "net.teramods.alicemod.item.NamelessAegisChestplate",
                    classLoaderName(NamelessAegisMarker.class), "alicemod", "alicemod:nameless_aegis_chestplate",
                    player.level().dimension().location().toString(), player.getUUID(), -1,
                    (wearing || sessionAttuned) ? EnumSet.of(PresenceState.REGISTERED, PresenceState.ACTIVE)
                            : EnumSet.of(PresenceState.REGISTERED),
                    Map.of("worn", Boolean.toString(wearing), "sessionAttuned", Boolean.toString(sessionAttuned),
                            "alive", Boolean.toString(healthy), "playerListRegistered", Boolean.toString(playerListRegistered),
                            "removed", Boolean.toString(removed), "health", Float.toString(player.getHealth()),
                            "frozenClear", Boolean.toString(frozenClear), "poseClear", Boolean.toString(poseClear),
                            "harmfulEffectCount", Long.toString(harmfulEffectCount)), tick));
            GRAPH.setState(key, PresenceState.ACTIVE, wearing || sessionAttuned, tick,
                    wearing || sessionAttuned ? "Aegis session active" : "Aegis session inactive");
            if (!healthy || !playerListRegistered || removed || !frozenClear || !poseClear || harmfulEffectCount > 0L) {
                GRAPH.appendExternalHistory(key, tick, "AEGIS_STATE_MISMATCH",
                        "wearing=" + wearing + ", attuned=" + sessionAttuned + ", healthy=" + healthy
                                + ", playerListRegistered=" + playerListRegistered + ", removed=" + removed
                                + ", frozenClear=" + frozenClear + ", poseClear=" + poseClear
                                + ", harmfulEffectCount=" + harmfulEffectCount);
            }
            UUID check = UecsExecutionAssurance.request("AEGIS_WATCHDOG_STATE_VERIFY", player.getUUID().toString(),
                    player.getUUID().toString(), tick, "existing chestplate watchdog post-maintenance snapshot");
            UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.STARTED, tick, "watchdog verification started");
            UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.COMPLETED, tick, "server state snapshot captured");
            if (healthy && playerListRegistered && !removed && frozenClear && poseClear && harmfulEffectCount == 0L) {
                UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.APPLIED, tick, "existing watchdog invariants hold");
                UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.VERIFIED, tick,
                        "health, registration, freeze, pose and harmful-effect postconditions verified");
                appendActionAudit("EXECUTION_VERIFIED", "AEGIS", "operation=" + check + " player=" + player.getUUID(), tick);
            } else {
                UecsExecutionAssurance.advance(check, UecsExecutionAssurance.Stage.FAILED, tick, "watchdog discrepancy recorded; original Aegis authority remains responsible for repair");
                appendActionAudit("EXECUTION_FAILED", "AEGIS", "operation=" + check + " player=" + player.getUUID(), tick);
            }
            observeEntity(player, tick);
            PresenceKey playerEntity = new PresenceKey(PresenceKind.ENTITY, "server:" + player.getUUID());
            GRAPH.link(key, playerEntity, PresenceRelation.OBSERVED_WITH, tick,
                    "chestplate session is attached to this player identity");
            PresenceKey manager = observeSubsystem("manager:nameless-aegis-protection",
                    "net.teramods.alicemod.sovereign.NamelessAegisProtection",
                    player.level().dimension().location().toString(), tick,
                    "post-maintenance server verification");
            GRAPH.link(key, manager, PresenceRelation.VERIFIED_BY, tick,
                    healthy && playerListRegistered && !removed && frozenClear && poseClear && harmfulEffectCount == 0L
                            ? "verified" : "discrepancy recorded");
        } catch (Throwable failure) { warnFailOpen("Aegis verification adapter", failure); }
    }

    public static void removeAegisState(UUID playerId, long tick) {
        if (!isEnabled() || playerId == null) return;
        PresenceKey key = new PresenceKey(PresenceKind.CUSTOM_OBJECT, "nameless-aegis-player:" + playerId);
        try {
            GRAPH.setState(key, PresenceState.ACTIVE, false, tick, "Player session ended");
            GRAPH.setState(key, PresenceState.REMOVED, true, tick, "Player session ended");
        } catch (Throwable failure) { warnFailOpen("Aegis session removal observation", failure); }
    }

    /**
     * Records an action performed by the existing sovereign sword. This adapter is observational:
     * it records whether the existing server-side erasure request started, but never decides or
     * changes the combat result itself.
     */
    public static void observeSovereignBladeAction(LivingEntity wielder, Entity target,
                                                   String hand, String action, boolean erasureStarted,
                                                   int terrainBlocks, long tick) {
        if (!isEnabled() || !UecsConfig.SOVEREIGN_BLADE_ADAPTER_ENABLED.get() || wielder == null) return;
        try {
            SovereignBladeAction observation = new SovereignBladeAction(wielder, target, hand, action,
                    erasureStarted, terrainBlocks);
            ADAPTERS.observe(observation, tick, GRAPH);
            PresenceKey blade = new PresenceKey(PresenceKind.CUSTOM_OBJECT,
                    "nameless-sovereign-blade:" + wielder.getUUID() + ":" + (hand == null ? "unknown" : hand));
            if (target != null) {
                observeEntity(target, tick);
                PresenceKey targetKey = new PresenceKey(PresenceKind.ENTITY,
                        (target.level().isClientSide ? "client:" : "server:") + target.getUUID());
                GRAPH.link(blade, targetKey, PresenceRelation.ATTACKED, tick,
                        "Authoritative sword action=" + (action == null ? "unknown" : action)
                                + "; digitalErasureStarted=" + erasureStarted);
                if (erasureStarted) GRAPH.link(blade, targetKey, PresenceRelation.ACTIVATED, tick,
                        "SovereignDigitalErasureService accepted exact target");
            }
            if (terrainBlocks > 0) GRAPH.link(blade,
                    observeSubsystem("manager:sovereign-digital-eraser",
                            "net.teramods.alicemod.sovereign.SovereignDigitalErasureService",
                            wielder.level().dimension().location().toString(), tick,
                            "Existing server-authoritative erasure service"),
                    PresenceRelation.SEVERED, tick, "terrainBlocks=" + terrainBlocks);
            UUID operationId = UecsExecutionAssurance.request("SOVEREIGN_BLADE_" + safe(action),
                    wielder.getUUID().toString(), target == null ? "none" : target.getUUID().toString(),
                    tick, "existing sword authority entered telemetry callback");
            UecsExecutionAssurance.advance(operationId, UecsExecutionAssurance.Stage.STARTED, tick,
                    "server-side action callback observed");
            UecsExecutionAssurance.advance(operationId, UecsExecutionAssurance.Stage.COMPLETED, tick,
                    "existing action method returned its current result");
            if (target != null && erasureStarted) {
                UecsExecutionAssurance.bindTarget(operationId, target.getUUID());
            } else if ("TERRAIN_SEVER".equals(action)) {
                if (terrainBlocks > 0) {
                    UecsExecutionAssurance.advance(operationId, UecsExecutionAssurance.Stage.APPLIED, tick,
                            "terrain changes observed; changedBlocks=" + terrainBlocks);
                    UecsExecutionAssurance.advance(operationId, UecsExecutionAssurance.Stage.VERIFIED, tick,
                            "bounded server ray confirmed at least one changed block");
                } else {
                    UecsExecutionAssurance.advance(operationId, UecsExecutionAssurance.Stage.FAILED, tick,
                            "no terrain change was observed by the existing ray operation");
                }
            } else if (target == null || !erasureStarted) {
                UecsExecutionAssurance.advance(operationId, UecsExecutionAssurance.Stage.FAILED, tick,
                        "no accepted exact-target erasure request was returned");
            }
            appendActionAudit("SOVEREIGN_BLADE", wielder.getUUID().toString(),
                    action + " | target=" + (target == null ? "none" : target.getUUID())
                            + " | erasureStarted=" + erasureStarted + " | terrainBlocks=" + Math.max(0, terrainBlocks)
                            + " | executionId=" + operationId, tick);
        } catch (Throwable failure) { warnFailOpen("Sovereign blade adapter", failure); }
    }

    /** Records exact-target erasure evidence without equating a missing lookup with terminal death. */
    public static void observeDigitalErasureResult(Entity targetEntity, UUID ownerId,
                                                   boolean terminalConfirmed, boolean worldRemoved,
                                                   String dimension, long tick) {
        if (!isEnabled() || targetEntity == null) return;
        UUID targetId = targetEntity.getUUID();
        try {
            boolean playerTarget = targetEntity instanceof net.minecraft.world.entity.player.Player;
            boolean verified = playerTarget ? terminalConfirmed : terminalConfirmed && worldRemoved;
            PresenceKey target = new PresenceKey(PresenceKind.ENTITY,
                    (targetEntity.level().isClientSide ? "client:" : "server:") + targetId);
            String stateEvidence = targetEntity.level() instanceof ServerLevel serverLevel
                    ? UecsEntityIntegrity.snapshot(targetEntity, serverLevel)
                    : "STATE_ATTEST unavailable=not_server_level";

            if (verified && !playerTarget) {
                GRAPH.setState(target, PresenceState.REMOVAL_REQUESTED, true, tick,
                        "Exact-target terminal removal verified by removal reason and both server indexes");
                GRAPH.markConfirmedRemoved(target, tick, stateEvidence);
            } else if (playerTarget && verified) {
                GRAPH.appendExternalHistory(target, tick, "PLAYER_DEATH_PIPELINE_CONFIRMED",
                        "Player remains registered by design; server death state was confirmed; " + stateEvidence);
            } else {
                GRAPH.setState(target, PresenceState.REMOVAL_REQUESTED, false, tick,
                        "Terminal state not confirmed; a missing lookup alone is insufficient");
                GRAPH.appendExternalHistory(target, tick,
                        SovereignErasureService.isPending(targetId) ? "ERASURE_RETRY_PENDING" : "ERASURE_UNCONFIRMED",
                        "terminalConfirmed=" + terminalConfirmed + ", bothIndexesAbsent=" + worldRemoved
                                + "; " + stateEvidence);
            }
            PresenceKey service = observeSubsystem("manager:sovereign-digital-eraser",
                    "net.teramods.alicemod.sovereign.SovereignDigitalErasureService", dimension, tick,
                    "three-second server-authoritative digital erasure state machine");
            if (ownerId != null) {
                PresenceKey owner = new PresenceKey(PresenceKind.CUSTOM_OBJECT, "erasure-owner:" + ownerId);
                GRAPH.link(owner, service, PresenceRelation.ACTIVATED, tick, "owner of terminal erasure");
            }
            if (verified) {
                UecsExecutionAssurance.completeTarget(targetId, true, true, tick,
                        "terminalConfirmed=" + terminalConfirmed + ", bothIndexesAbsent=" + worldRemoved
                                + ", playerTarget=" + playerTarget);
            } else if (!SovereignErasureService.isPending(targetId)) {
                UecsExecutionAssurance.completeTarget(targetId, false, false, tick,
                        "terminal result unconfirmed; no exact-target retry remains; " + stateEvidence);
            }
            appendActionAudit("DIGITAL_ERASURE_RESULT", targetId.toString(),
                    "terminalConfirmed=" + terminalConfirmed + ", bothIndexesAbsent=" + worldRemoved
                            + ", playerTarget=" + playerTarget + ", dimension=" + safe(dimension), tick);
        } catch (Throwable failure) { warnFailOpen("Digital-erasure reconciliation", failure); }
    }

    /** Final callback after the bounded retry state machine has stopped. */
    public static void observeDigitalErasureRetryFailure(UUID targetId, UUID ownerId, String dimension,
                                                         long tick, String reason) {
        if (!isEnabled() || targetId == null) return;
        try {
            PresenceKey target = new PresenceKey(PresenceKind.ENTITY, "server:" + targetId);
            GRAPH.setState(target, PresenceState.REMOVAL_REQUESTED, false, tick,
                    "Retry ended without proof of terminal removal");
            GRAPH.appendExternalHistory(target, tick, "ERASURE_RETRY_EXHAUSTED",
                    safe(reason) + "; absence and death are not inferred from missing lookups");
            UecsExecutionAssurance.completeTarget(targetId, false, false, tick, safe(reason));
            PresenceKey service = observeSubsystem("manager:sovereign-digital-eraser",
                    "net.teramods.alicemod.sovereign.SovereignDigitalErasureService", dimension, tick,
                    "bounded exact-target retry ended without terminal proof");
            if (ownerId != null) GRAPH.link(new PresenceKey(PresenceKind.CUSTOM_OBJECT,
                    "erasure-owner:" + ownerId), service, PresenceRelation.ACTIVATED, tick,
                    "owner of unconfirmed terminal request");
            appendActionAudit("DIGITAL_ERASURE_UNCONFIRMED", targetId.toString(), safe(reason), tick);
        } catch (Throwable failure) { warnFailOpen("Digital-erasure retry failure report", failure); }
    }

    public static void observeRenderedEntity(Entity entity, long tick) {
        if (!isEnabled() || entity == null || !UecsConfig.CLIENT_RENDER_ADAPTER_ENABLED.get()
                || UecsConfig.MONITOR_MODE.get() == UecsMonitorMode.NORMAL) return;
        try {
            String id = entity.getUUID().toString();
            Long previous = RENDER_SAMPLE_TICKS.get(id);
            if (previous != null && tick - previous < 100L) return;
            if (RENDER_SAMPLE_TICKS.size() > 8192) RENDER_SAMPLE_TICKS.clear();
            RENDER_SAMPLE_TICKS.put(id, tick);
            PresenceKey key = new PresenceKey(PresenceKind.RENDER_ONLY, "rendered-entity:" + id);
            GRAPH.observe(new PresenceObservation(key, entity.getClass().getName(), classLoaderName(entity.getClass()),
                    "unknown", "", entity.level().dimension().location().toString(), null, entity.getId(),
                    EnumSet.of(PresenceState.RENDERED), Map.of("source", "RenderLivingEvent.Pre",
                    "underlyingEntity", id), tick));
            PresenceKey entityKey = new PresenceKey(PresenceKind.ENTITY,
                    (entity.level().isClientSide ? "client:" : "server:") + id);
            GRAPH.link(key, entityKey, PresenceRelation.RENDERED_BY, tick, "client render observation");
        } catch (Throwable failure) { warnFailOpen("Render adapter", failure); }
    }

    public static void observeHudRender(String overlayId, long tick) {
        if (!isEnabled() || !UecsConfig.CLIENT_RENDER_ADAPTER_ENABLED.get()) return;
        try {
            String id = overlayId == null ? "unknown" : overlayId;
            long previous = HUD_SAMPLE_TICKS.getOrDefault(id, Long.MIN_VALUE);
            if (previous != Long.MIN_VALUE && tick - previous < 100L) return;
            if (HUD_SAMPLE_TICKS.size() > 128) HUD_SAMPLE_TICKS.clear();
            HUD_SAMPLE_TICKS.put(id, tick);
            observeSubsystem("hud:" + id,
                    "net.minecraftforge.client.event.RenderGuiOverlayEvent", "client", tick,
                    "HUD overlay sampled at most once per 100 ticks; individual draw calls are not introspected");
        }
        catch (Throwable failure) { warnFailOpen("HUD adapter", failure); }
    }

    public static void observeNetworkActivity(String packetType, String direction, long tick) {
        if (!isEnabled() || !UecsConfig.NETWORK_ADAPTER_ENABLED.get()) return;
        try {
            String type = packetType == null ? "unknown" : packetType;
            long previous = NETWORK_SAMPLE_TICKS.getOrDefault(type, Long.MIN_VALUE);
            if (previous != Long.MIN_VALUE && tick - previous < 20L) return;
            if (NETWORK_SAMPLE_TICKS.size() > 256) NETWORK_SAMPLE_TICKS.clear();
            NETWORK_SAMPLE_TICKS.put(type, tick);
            PresenceKey packet = new PresenceKey(PresenceKind.NETWORK_REPLICA,
                    "alicemod:main:" + type + ":" + (direction == null ? "unknown" : direction));
            GRAPH.observe(new PresenceObservation(packet, "net.teramods.alicemod.network." + type,
                    classLoaderName(UECS.class), "alicemod", "alicemod:main", "network", null, -1,
                    EnumSet.of(PresenceState.NETWORK_PRESENT), Map.of("direction", safe(direction),
                    "authority", "server"), tick));
            PresenceKey channel = observeSubsystem("network:alicemod-main-channel",
                    "net.teramods.alicemod.network.NetworkHandler", "network", tick, "SimpleChannel activity");
            GRAPH.link(channel, packet, PresenceRelation.REPLICATED_BY, tick, "rate-limited packet metadata observation");
        } catch (Throwable failure) { warnFailOpen("Network adapter", failure); }
    }

    public static void observeTaskState(String stableId, String taskClass, boolean active, long tick) {
        if (!isEnabled() || stableId == null || stableId.isBlank()) return;
        try {
            PresenceKey key = new PresenceKey(PresenceKind.TASK, stableId);
            GRAPH.observe(new PresenceObservation(key, safe(taskClass), classLoaderName(UECS.class),
                    "alicemod", "", "server", null, -1,
                    active ? EnumSet.of(PresenceState.REGISTERED, PresenceState.ACTIVE, PresenceState.TICKING)
                            : EnumSet.of(PresenceState.REGISTERED),
                    Map.of("observation", "explicit manager checkpoint"), tick));
            UecsRuntimeIntegrity.heartbeat(stableId, taskClass, active, tick);
        } catch (Throwable failure) { warnFailOpen("Task adapter", failure); }
    }

    public static boolean startStaticScan(MinecraftServer server) {
        if (!isEnabled() || !UecsConfig.STATIC_SCAN_ENABLED.get() || server == null) return false;
        if (!STATIC_SCAN_RUNNING.compareAndSet(false, true)) return false;
        Path modsDir = FMLPaths.MODSDIR.get();
        CompletableFuture.supplyAsync(() -> {
            UecsRuntimeIntegrity.heartbeat("uecs:static-jar-scan-worker", UecsStaticJarScanner.class.getName(), true, server.getTickCount());
            try { return UecsStaticJarScanner.scan(modsDir); }
            finally { UecsRuntimeIntegrity.heartbeat("uecs:static-jar-scan-worker", UecsStaticJarScanner.class.getName(), false, server.getTickCount()); }
        }).whenComplete((snapshot, failure) -> {
                    try {
                        server.execute(() -> {
                            try {
                                if (failure != null) {
                                    warnFailOpen("Static JAR scan", failure);
                                    appendActionAudit("STATIC_SCAN_FAILED", "mods", failure.getClass().getSimpleName(), server.getTickCount());
                                    if (FULL_REPORT_AFTER_SCAN.getAndSet(false)) {
                                        writeFullDiagnosticsReport(server, "FAILED: " + failure.getClass().getSimpleName());
                                    }
                                    return;
                                }
                                staticScanSnapshot = snapshot;
                                writeStaticScanReport(snapshot);
                                appendActionAudit("STATIC_SCAN_COMPLETE", "mods", snapshot.summary(), server.getTickCount());
                                if (FULL_REPORT_AFTER_SCAN.getAndSet(false)) {
                                    writeFullDiagnosticsReport(server, "COMPLETED");
                                }
                            } finally { STATIC_SCAN_RUNNING.set(false); }
                        });
                    } catch (Throwable stoppedServer) {
                        STATIC_SCAN_RUNNING.set(false);
                    }
                });
        return true;
    }

    /**
     * Runs the same diagnostic groups exposed by the individual commands and writes one combined report.
     * Existing /uecs subcommands remain available; the static JAR scan is explicitly user-triggered and asynchronous.
     */
    public static String collectFullDiagnostics(MinecraftServer server) {
        if (!isEnabled() || server == null) return "UECS is disabled or the server is unavailable.";

        // One-shot inventory only: do not enable continuous high-volume cross-mod tracing.
        try { SovereignCrossModDiagnostics.snapshotRuntime(); }
        catch (Throwable failure) { warnFailOpen("Cross-mod one-shot snapshot", failure); }

        boolean scanEnabled = UecsConfig.STATIC_SCAN_ENABLED.get();
        boolean scanStarted = false;
        if (scanEnabled) {
            FULL_REPORT_AFTER_SCAN.set(true);
            scanStarted = startStaticScan(server);
            if (!scanStarted && !STATIC_SCAN_RUNNING.get()) FULL_REPORT_AFTER_SCAN.set(false);
        }

        String scanState = scanStarted ? "RUNNING" : (STATIC_SCAN_RUNNING.get() ? "ALREADY_RUNNING"
                : (staticScanSnapshot == null ? "NOT_RUN_OR_DISABLED" : "USING_LAST_COMPLETED_SCAN"));
        writeFullDiagnosticsReport(server, scanState);
        appendActionAudit("FULL_DIAGNOSTIC_REPORT", "UECS", "scan=" + scanState, server.getTickCount());
        return "UECS all-in-one diagnostics collected. Report: config/alicemod/uecs-full-report.txt; "
                + "static scan=" + scanState + (scanEnabled ? "; static inventory: config/alicemod/uecs-static-scan.txt" : "");
    }

    private static void writeFullDiagnosticsReport(MinecraftServer server, String scanState) {
        if (server == null) return;
        try {
            ArrayList<String> lines = new ArrayList<>(256);
            lines.add("UECS FULL DIAGNOSTIC REPORT");
            lines.add("capturedAt=" + Instant.now());
            lines.add("serverTick=" + server.getTickCount());
            lines.add("");
            lines.add("[STATUS]");
            lines.add(statusLine());
            lines.add("");
            lines.add("[EXECUTION ASSURANCE - RECENT]");
            lines.addAll(executionLines(50));
            lines.add("pendingExactTargetOperations=" + UecsExecutionAssurance.pendingCount());
            lines.add("");
            lines.add("[RUNTIME INTEGRITY / MIXIN / SESSION / ENVIRONMENT]");
            lines.addAll(integrityLines(server.getTickCount()));
            lines.add("");
            lines.add("[ADAPTERS]");
            lines.addAll(adapterLines());
            lines.add("");
            lines.add("[CAPABILITY MATRIX]");
            lines.addAll(capabilityMatrixLines());
            for (PresenceKind kind : PresenceKind.values()) {
                lines.add("");
                lines.add("[CAPABILITIES " + kind.name() + "]");
                lines.addAll(capabilityLines(kind));
                lines.add("[POLICY " + kind.name() + "]");
                lines.addAll(policyLines(kind));
            }
            lines.add("");
            lines.add("[RECENT HISTORY - MEMORY]");
            lines.addAll(historyLines(30));
            lines.add("");
            lines.add("[RECENT HISTORY - SAVED DATA]");
            java.util.List<String> persisted = persistedHistoryLines(server, 30);
            lines.addAll(persisted.isEmpty() ? java.util.List.of("No persisted UECS journal entries.") : persisted);
            lines.add("");
            lines.add("[CROSS-MOD RUNTIME SNAPSHOT]");
            lines.add("One-shot runtime inventory is written to logs/alicemod-crossmod-debug.log; continuous trace remains opt-in.");
            lines.add("");
            lines.add("[STATIC SCAN]");
            lines.add("state=" + scanState + "; report=config/alicemod/uecs-static-scan.txt");
            UecsStaticScanSnapshot scan = staticScanSnapshot;
            if (scan != null) lines.add(scan.summary());
            lines.add("");
            lines.add("[BOUNDARIES]");
            lines.add("UECS is observation-first. It does not acquire arbitrary third-party removal, quiesce, or restore authority.");
            lines.add("EntityLeaveLevelEvent is not proof of permanent deletion; chunk unload and dimension transfer remain possible.");
            lines.add("Static scan parses class metadata and constant-pool reference counts only; it does not infer call graphs or transformer order.");
            lines.add("Unavailable JVM/agent/JVMTI/heap capabilities remain explicitly unavailable; no global heap scan is performed.");
            lines.add("Mixin postApply callbacks prove the transformation callback completed, not that every optional injection changed a live method or rendered pixels.");
            lines.add("Tracked task heartbeats cover only explicitly registered AliceMOD/UECS tasks; no global thread kill/restart or stack sweep is performed.");
            lines.add("The config session marker detects an unclean prior server session only when the startup marker was successfully written; it cannot diagnose crashes before Forge server lifecycle events.");
            lines.add("Client HUD overlay POST observation is client-local and is not proof that every remote client displayed pixels.");

            Path directory = FMLPaths.CONFIGDIR.get().resolve("alicemod");
            Files.createDirectories(directory);
            Files.writeString(directory.resolve("uecs-full-report.txt"), String.join("\n", lines) + "\n",
                    StandardCharsets.UTF_8);
        } catch (Throwable failure) {
            warnFailOpen("Full diagnostic report write", failure);
        }
    }

    public static UecsStaticScanSnapshot staticScanSnapshot() { return staticScanSnapshot; }
    public static boolean staticScanRunning() { return STATIC_SCAN_RUNNING.get(); }

    private static void writeStaticScanReport(UecsStaticScanSnapshot snapshot) {
        if (snapshot == null) return;
        try {
            Path directory = FMLPaths.CONFIGDIR.get().resolve("alicemod");
            Files.createDirectories(directory);
            StringBuilder out = new StringBuilder("UECS static JAR inventory (does not load or execute scanned classes)\n")
                    .append(snapshot.summary()).append("\nMod IDs: ").append(snapshot.modIds())
                    .append("\nSample classes:\n");
            for (String name : snapshot.sampleClasses()) out.append(name).append('\n');
            out.append("Warnings:\n");
            for (String warning : snapshot.warnings()) out.append(warning).append('\n');
            out.append("Parsed declarations: fields and methods; constant-pool references are counts only.\n")
                    .append("Not inferred: bytecode call graph, method bodies, live transformer order/history, arbitrary heap references.\n");
            Files.writeString(directory.resolve("uecs-static-scan.txt"), out.toString(), StandardCharsets.UTF_8);
        } catch (Throwable failure) { warnFailOpen("Static scan report write", failure); }
    }

    private static void appendActionAudit(String type, String target, String detail, long tick) {
        try { GRAPH.appendExternalHistory(null, tick, type, target + " | " + detail); }
        catch (Throwable ignored) { /* diagnostics must never affect gameplay */ }
    }

    /** Extension point for known managers, renderers, network channels and custom registries. */
    public static PresenceKey observeSubsystem(String stableId, String className, String dimension,
                                               long tick, String evidence) {
        if (!isEnabled()) return null;
        if (stableId != null && stableId.startsWith("manager:") && !UecsConfig.MANAGER_ADAPTER_ENABLED.get()) return null;
        try {
            PresenceKey key = new PresenceKey(PresenceKind.CUSTOM_OBJECT, stableId);
            GRAPH.observe(new PresenceObservation(key, className, classLoaderName(UECS.class),
                    "alicemod", "", dimension, null, -1,
                    EnumSet.of(PresenceState.REGISTERED, PresenceState.ACTIVE),
                    Map.of("evidence", evidence == null ? "explicit adapter" : evidence), tick));
            return key;
        } catch (Throwable failure) { warnFailOpen("Subsystem adapter", failure); return null; }
    }

    /** Unknown is explicit and evidence-backed; UECS never invents identities from class names alone. */
    public static void observeUnknown(String stableId, Object subject, String discoveryPath, long tick) {
        if (!isEnabled() || stableId == null || stableId.isBlank()) return;
        try {
            Class<?> type = subject == null ? Object.class : subject.getClass();
            GRAPH.observe(new PresenceObservation(new PresenceKey(PresenceKind.UNKNOWN, stableId),
                    type.getName(), classLoaderName(type), "unknown", "", "unknown", null, -1,
                    EnumSet.of(PresenceState.UNKNOWN),
                    Map.of("discoveryPath", discoveryPath == null ? "explicit" : discoveryPath), tick));
        } catch (Throwable failure) { warnFailOpen("Unknown-presence adapter", failure); }
    }

    public static PresenceCapabilityProfile capabilities(PresenceKind kind) {
        return PresenceCapabilityProfile.forKind(kind == null ? PresenceKind.UNKNOWN : kind);
    }

    public static void onServerTick(MinecraftServer server) {
        if (server == null || !isEnabled()) return;
        try {
            if (lastServer != server) {
                lastServer = server;
                lastMetricTick = Long.MIN_VALUE;
            }
            long tick = server.getTickCount();
            observeTaskState("uecs:server-tick-monitor", UECS.class.getName(), true, tick);
            UecsExecutionAssurance.expirePending(tick, 1200L);
            if (tick % 200L == 0L) UecsSessionMarker.checkpoint(tick, "running");
            int interval = UecsConfig.JVM_SAMPLE_INTERVAL_TICKS.get();
            if (lastMetricTick != Long.MIN_VALUE && tick - lastMetricTick < interval) return;
            lastMetricTick = tick;
            runtimeSnapshot = sampleJvm();
            GRAPH.configureLimits(UecsConfig.MAX_RECORDS.get(), 16384, UecsConfig.HISTORY_LIMIT.get());
            observeTaskState("jvm:management-snapshot", "java.lang.management.ThreadMXBean", true, tick);
            observeThreadAggregate(runtimeSnapshot, tick);
            if (UecsConfig.PERSISTENCE_ADAPTER_ENABLED.get()) {
                int persistInterval = UecsConfig.PERSIST_INTERVAL_TICKS.get();
                if (lastJournalTick == Long.MIN_VALUE || tick - lastJournalTick >= persistInterval) {
                    lastJournalTick = tick;
                    UecsJournalSavedData journal = UecsJournalSavedData.get(server);
                    if (journal != null) {
                        journal.replace(historyLines(128));
                        observeSubsystem("persistence:uecs-bounded-journal",
                                UecsJournalSavedData.class.getName(), server.overworld().dimension().location().toString(),
                                tick, "SavedData checkpoint of bounded diagnostic history");
                    }
                }
            }
        } catch (Throwable failure) {
            warnFailOpen("JVM metrics sample", failure);
        }
    }

    private static void observeThreadAggregate(UecsRuntimeSnapshot metrics, long tick) {
        try {
            PresenceKey key = new PresenceKey(PresenceKind.THREAD, "jvm:thread-aggregate");
            GRAPH.observe(new PresenceObservation(key, "java.lang.management.ThreadMXBean",
                    classLoaderName(UECS.class), "jvm", "", "process", null, -1,
                    EnumSet.of(PresenceState.ACTIVE),
                    Map.of("live", Integer.toString(metrics.liveThreadCount()),
                            "daemon", Integer.toString(metrics.daemonThreadCount()),
                            "peak", Integer.toString(metrics.peakThreadCount()),
                            "identityPrecision", "aggregate-only; thread names/stacks not enumerated"), tick));
        } catch (Throwable failure) { warnFailOpen("Thread aggregate adapter", failure); }
    }

    private static UecsRuntimeSnapshot sampleJvm() {
        ClassLoadingMXBean classes = ManagementFactory.getClassLoadingMXBean();
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long gcCount = 0L;
        long gcMillis = 0L;
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (collector.getCollectionCount() >= 0) gcCount += collector.getCollectionCount();
            if (collector.getCollectionTime() >= 0) gcMillis += collector.getCollectionTime();
        }
        return new UecsRuntimeSnapshot(System.currentTimeMillis(), classes.getLoadedClassCount(),
                classes.getTotalLoadedClassCount(), classes.getUnloadedClassCount(),
                threads.getThreadCount(), threads.getDaemonThreadCount(), threads.getPeakThreadCount(),
                heap.getUsed(), heap.getCommitted(), heap.getMax(), gcCount, gcMillis);
    }

    public static String statusLine() {
        UecsRuntimeSnapshot metrics = runtimeSnapshot;
        UecsMonitorMode mode = UecsConfig.MONITOR_MODE.get();
        return "UECS=" + (isEnabled() ? "ON" : "OFF") + " | mode=" + mode
                + " | nodes=" + GRAPH.size() + " edges=" + GRAPH.edgeCount()
                + " history=" + GRAPH.historySize()
                + " entities=" + GRAPH.count(PresenceKind.ENTITY)
                + " blockEntities=" + GRAPH.count(PresenceKind.BLOCK_ENTITY)
                + " actors=" + GRAPH.count(PresenceKind.CUSTOM_ACTOR)
                + " aegisPlayers=" + GRAPH.countStableIdPrefix(PresenceKind.CUSTOM_OBJECT, "nameless-aegis-player:")
                + " sovereignBladeOwners=" + GRAPH.countStableIdPrefix(PresenceKind.CUSTOM_OBJECT, "nameless-sovereign-blade:")
                + " rendered=" + GRAPH.count(PresenceKind.RENDER_ONLY)
                + " networkReplicas=" + GRAPH.count(PresenceKind.NETWORK_REPLICA)
                + " tasks=" + GRAPH.count(PresenceKind.TASK)
                + " unknown=" + GRAPH.count(PresenceKind.UNKNOWN)
                + " leaveObservedUnverified=" + GRAPH.countState(PresenceState.REMOVAL_REQUESTED)
                + " | JVM classes=" + metrics.loadedClassCount()
                + " threads=" + metrics.liveThreadCount()
                + " staticScan=" + (STATIC_SCAN_RUNNING.get() ? "running" : (staticScanSnapshot == null ? "not-run" : staticScanSnapshot.summary()))
                + " adapters=" + ADAPTERS.adapters().size()
                + " directHooks=" + directObservationHookLines().size()
                + " executionRecords=" + UecsExecutionAssurance.size()
                + " pendingExecutions=" + UecsExecutionAssurance.pendingCount()
                + " staleTrackedTasks=" + UecsRuntimeIntegrity.staleTaskCount(lastServer == null ? 0L : lastServer.getTickCount())
                + " mixinPostApply=" + UecsMixinAuditPluginAppliedCount()
                + " heapUsedMB=" + (metrics.heapUsedBytes() < 0 ? "unknown" : metrics.heapUsedBytes() / 1048576L);
    }

    private static int UecsMixinAuditPluginAppliedCount() {
        try { return net.teramods.alicemod.mixin.UECSMixinAuditPlugin.snapshotLines().stream()
                .filter(line -> line.startsWith("POST_APPLY ")).toList().size(); }
        catch (Throwable ignored) { return -1; }
    }

    public static java.util.List<String> historyLines(int limit) {
        return GRAPH.history(limit).stream().map(event -> "[t=" + event.serverTick() + "] "
                + event.operation() + " " + (event.key() == null ? "system" : event.key().externalForm())
                + " " + event.detail()).toList();
    }

    public static java.util.List<String> adapterLines() {
        ArrayList<String> lines = new ArrayList<>(ADAPTERS.statusLines());
        lines.addAll(directObservationHookLines());
        return java.util.List.copyOf(lines);
    }
    private static java.util.List<String> directObservationHookLines() {
        return java.util.List.of(
                "DIRECT_HOOK CUSTOM_ACTOR=NamelessPrincessAuthority + PrincessPresenceSavedData + SovereignActorRuntime",
                "DIRECT_HOOK AEGIS=NamelessAegisProtection watchdog/session observer",
                "DIRECT_HOOK RENDER_ONLY=UecsClientEvents entity-render sampling",
                "DIRECT_HOOK HUD=UecsClientEvents overlay sampling",
                "DIRECT_HOOK NETWORK_REPLICA=NetworkHandler + AliceVfxPacket metadata only",
                "DIRECT_HOOK PERSISTENCE=UECS SavedData journal + existing Princess/Alice SavedData references",
                "DIRECT_HOOK TASK_THREAD=explicit manager checkpoints + JMX aggregate sampling",
                "DIRECT_HOOK REGISTRY=Forge item/block/entity/block-entity registry census",
                "DIRECT_HOOK CROSSMOD=one-shot resource inventory; third-party reflection remains disabled",
                "DIRECT_HOOK EXECUTION_ASSURANCE=bounded idempotent phase ledger; no gameplay retry authority",
                "DIRECT_HOOK THREAD_HEARTBEAT=explicit task threads + targeted JMX liveness sampling",
                "DIRECT_HOOK MIXIN_AUDIT=IMixinConfigPlugin shouldApply/preApply/postApply callbacks",
                "DIRECT_HOOK SESSION=atomic config session marker + existing SavedData diagnostic journal",
                "DIRECT_HOOK BOSSBAR=server viewer registration + client boss_health overlay POST separately");
    }
    public static java.util.List<String> capabilityMatrixLines() { return UecsCapabilityMatrix.lines(); }
    public static java.util.List<String> capabilityLines(PresenceKind kind) {
        PresenceCapabilityProfile profile = capabilities(kind);
        return profile.values().entrySet().stream()
                .map(entry -> entry.getKey().name() + "=" + entry.getValue().name()).toList();
    }
    public static java.util.List<String> policyLines(PresenceKind kind) {
        return java.util.Arrays.stream(PresenceCapability.values())
                .map(capability -> {
                    UecsControlDecision decision = UecsPolicyEngine.assess(kind, capability);
                    return capability.name() + " availability=" + decision.availability()
                            + " policyAllows=" + decision.policyAllows() + " | " + decision.reason();
                }).toList();
    }

    public static java.util.List<String> persistedHistoryLines(MinecraftServer server, int limit) {
        try {
            UecsJournalSavedData data = UecsJournalSavedData.get(server);
            if (data == null) return java.util.List.of();
            java.util.List<String> values = data.entries();
            return values.subList(Math.max(0, values.size() - Math.max(1, Math.min(128, limit))), values.size());
        } catch (Throwable failure) { warnFailOpen("Persisted journal read", failure); return java.util.List.of(); }
    }

    private static double finite(double value) { return Double.isFinite(value) ? value : 0.0D; }
    private static String safe(String value) { return value == null ? "unknown" : value; }
    private static void warnFailOpen(String subsystem, Throwable failure) {
        if (FAILURE_WARNING_LOGGED.compareAndSet(false, true))
            AliceMOD.LOGGER.warn("UECS {} failed; existing AliceMOD subsystem continues independently", subsystem, failure);
    }

    private static String classLoaderName(Class<?> type) {
        ClassLoader loader = type == null ? null : type.getClassLoader();
        return loader == null ? "<bootstrap>" : loader.getClass().getName();
    }

    /** Marker class keeps UECS code independent from any Minecraft Actor representation. */
    private static final class SovereignActorMarker { }
    private static final class NamelessAegisMarker { }
}
