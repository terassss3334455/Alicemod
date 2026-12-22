package net.teramods.alicemod.sovereign.aegis;

import net.teramods.alicemod.AliceMOD;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.sovereign.PrincessPresenceSavedData;
import net.teramods.alicemod.sovereign.actor.SovereignActorRuntime;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Startup bootstrap, module isolation, canonical snapshot validation and fail-safe recovery for SOVEREIGN AEGIS. */
public final class SovereignAegisEngine {
    public enum Module { CORE, PRINCESS_CORE, ACTOR_RUNTIME, PERSISTENCE, INTEGRITY, COMBAT_STATE,
        SUMMON_PIPELINE, COMMAND_REGISTRATION, JAVA_AGENT, NATIVE_ENGINE, FORGE_ADAPTER, RECOVERY }
    public enum Health { NORMAL, DEGRADED, UNAVAILABLE, RECOVERING, FAILED }
    private record Status(Health health, String detail, long changedAt) { }

    private static final AtomicBoolean INITIALIZED = new AtomicBoolean();
    private static final AtomicBoolean SERVER_STALL_REPORTED = new AtomicBoolean();
    private static volatile ScheduledExecutorService watchdog;
    private static volatile boolean serverActive;
    private static volatile boolean integratedServer;
    /** Last observed logical server thread; only sampled read-only by the watchdog. */
    private static volatile Thread serverThread;
    private static volatile long lastServerHeartbeatNanos;
    private static volatile long lastServerHeartbeatTick = Long.MIN_VALUE;
    private static final Map<Module, Status> STATUS = new EnumMap<>(Module.class);
    private static volatile SovereignAegisLedger.State lastGood;
    private static volatile String lastDigest = "";
    private static volatile String lastIncident = "";
    private static volatile long lastCheckpointTick = Long.MIN_VALUE;
    private static volatile long lastGoodSequence;
    /** Set when the optional startup Agent detects altered AliceMOD class bytes. */
    private static volatile boolean runtimeIntegrityTampered;
    private static volatile PrincessSummonAttempt activePrincessSummon;

    private static final class PrincessSummonAttempt {
        final UUID token;
        final MinecraftServer server;
        final UUID requesterId;
        final String requestedDimension;
        final long startedTick;

        PrincessSummonAttempt(UUID token, MinecraftServer server, UUID requesterId,
                              String requestedDimension, long startedTick) {
            this.token = token;
            this.server = server;
            this.requesterId = requesterId;
            this.requestedDimension = requestedDimension;
            this.startedTick = startedTick;
        }
    }

    private SovereignAegisEngine() { }

    /** Called from Forge common setup before any world opens; no in-game reload is required. */
    public static synchronized void initializeEarly() {
        if (!INITIALIZED.compareAndSet(false, true)) return;
        set(Module.CORE, Health.NORMAL, "Java 17 core ready");
        set(Module.PRINCESS_CORE, classAvailable("net.teramods.alicemod.sovereign.PrincessPresenceSavedData")
                ? Health.NORMAL : Health.FAILED, "Existing Princess presence authority retained");
        set(Module.ACTOR_RUNTIME, classAvailable("net.teramods.alicemod.sovereign.actor.SovereignActorRuntime")
                ? Health.NORMAL : Health.FAILED, "Existing independent Actor runtime retained");
        boolean agentActive = SovereignAegisAgent.isActive();
        set(Module.JAVA_AGENT, agentActive ? Health.NORMAL : Health.DEGRADED,
                agentActive ? "Read-only Agent loaded at JVM startup; runtime Attach is disabled"
                        : "Optional read-only Agent is packaged but not active; runtime Attach is disabled; Java/Forge protection remains active");
        boolean nativeLoaded = SovereignAegisNative.initialize();
        set(Module.NATIVE_ENGINE, nativeLoaded ? Health.NORMAL : Health.DEGRADED,
                nativeLoaded ? SovereignAegisNative.status() : SovereignAegisNative.status() + "; Java SHA-256/FNV fallback active");
        SovereignAegisRuntimeIntegrity.Result integrity = SovereignAegisRuntimeIntegrity.verify();
        if (!integrity.manifestAvailable()) {
            set(Module.INTEGRITY, Health.DEGRADED, "Runtime class/resource manifest unavailable: " + integrity.summary()
                    + "; Java state/journal integrity remains active");
        } else if (!integrity.valid()) {
            // This check reads packaged resources through ModLauncher’s shared classloader.
            // Mixin-transformed classes and non-unique paths such as META-INF/mods.toml can
            // legitimately resolve to bytes that differ from the build-time source entry.
            // Such a resource lookup is not evidence that the loaded AliceMOD bytecode was
            // rewritten, so it must never disable Princess / Sovereign Blade combat commits.
            set(Module.INTEGRITY, Health.DEGRADED, "Non-authoritative classloader resource fingerprint warning: "
                    + integrity.summary() + "; gameplay remains enabled and journal validation is active");
        } else {
            set(Module.INTEGRITY, Health.NORMAL, "Build-time SHA-256 verified " + integrity.checkedEntries() + " core classes/resources");
        }
        set(Module.COMBAT_STATE, Health.NORMAL, "Actor action/phase/encounter-integrity fields included; no Entity HP or hitbox added");
        set(Module.SUMMON_PIPELINE, Health.DEGRADED, "Waiting for the server-owned summon transaction and first Actor journal commit");
        set(Module.COMMAND_REGISTRATION, Health.DEGRADED, "Waiting for the live server command dispatcher audit");
        set(Module.FORGE_ADAPTER, Health.NORMAL, "Forge lifecycle hooks registered by mod event discovery");
        set(Module.PERSISTENCE, Health.UNAVAILABLE, "Waiting for a world save directory");
        set(Module.RECOVERY, Health.NORMAL, "Recovery enabled; ambiguous or conflicting copies fail closed");
        auditAgentClassFingerprints();
        startWatchdog();
        AliceMOD.LOGGER.info("[SOVEREIGN_AEGIS] initialized at mod startup; agentPremain={}, runtimeAttach=false, externalHelper=false, native={}, restartRequired=false",
                agentActive, nativeLoaded);
    }

    /** Forge lifecycle notification; safe to call from the server thread only. */
    public static synchronized void serverStarted(MinecraftServer server) {
        serverActive = true;
        integratedServer = server != null && server.isSingleplayer() && !server.isDedicatedServer();
        serverThread = Thread.currentThread();
        lastServerHeartbeatTick = Long.MIN_VALUE;
        lastServerHeartbeatNanos = System.nanoTime();
        SERVER_STALL_REPORTED.set(false);
        // A server lifecycle always starts with a fresh in-memory ticket. Durable
        // SavedData/Actor identity is reconciled by the existing first-tick recovery.
        activePrincessSummon = null;
        set(Module.SUMMON_PIPELINE, Health.DEGRADED,
                "Server lifecycle started; waiting for command/item summon transaction");
        set(Module.COMMAND_REGISTRATION, Health.DEGRADED,
                "Server lifecycle started; awaiting dispatcher registration audit");
    }

    /** Cheap heartbeat. The watchdog thread never touches Minecraft objects or world state. */
    public static void serverHeartbeat(long tick) {
        serverThread = Thread.currentThread();
        lastServerHeartbeatTick = tick;
        lastServerHeartbeatNanos = System.nanoTime();
        if (SERVER_STALL_REPORTED.compareAndSet(true, false)) {
            set(Module.FORGE_ADAPTER, Health.RECOVERING, "Server tick heartbeat resumed; live reconciliation will run on the server thread");
        }
    }

    public static synchronized void serverStopped() {
        serverActive = false;
        integratedServer = false;
        serverThread = null;
        SERVER_STALL_REPORTED.set(false);
        activePrincessSummon = null;
        set(Module.SUMMON_PIPELINE, Health.DEGRADED, "Server stopped; pending in-memory summon ticket cleared");
    }


    /**
     * Opens a single server-thread summon transaction. The ticket prevents duplicate or
     * re-entrant command/item invocations from creating competing Actor identities.
     * No Entity, command dispatcher, or world object is ever mutated by the watchdog.
     */
    public static synchronized UUID beginPrincessSummon(MinecraftServer server, ServerLevel level,
                                                          Vec3 position, float yaw, UUID requesterId) {
        if (server == null || level == null || position == null || !server.isSameThread()
                || level.getServer() != server || level.isClientSide
                || !Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)
                || !Float.isFinite(yaw)
                || net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate
                    .shouldBlock("nameless-princess-summon", "beginPrincessSummon")) {
            return null;
        }
        if (!INITIALIZED.get()) initializeEarly();
        PrincessSummonAttempt previous = activePrincessSummon;
        if (previous != null) {
            if (previous.server == server && server.getTickCount() - previous.startedTick <= 100L) {
                set(Module.SUMMON_PIPELINE, Health.DEGRADED,
                        "Duplicate/re-entrant summon request coalesced while another summon transaction is active");
                AliceMOD.LOGGER.warn("[SOVEREIGN_AEGIS] rejected overlapping Princess summon request: activeRequester={} incomingRequester={} activeTick={} currentTick={}",
                        previous.requesterId, requesterId, previous.startedTick, server.getTickCount());
                return null;
            }
            // A previous server/session cannot retain a lock across a completed lifecycle.
            activePrincessSummon = null;
            AliceMOD.LOGGER.warn("[SOVEREIGN_AEGIS] discarded stale summon transaction after lifecycle/tick timeout");
        }
        UUID token = UUID.randomUUID();
        activePrincessSummon = new PrincessSummonAttempt(token, server, requesterId,
                level.dimension().location().toString(), server.getTickCount());
        set(Module.SUMMON_PIPELINE, Health.RECOVERING,
                "Summon transaction opened on the authoritative server thread; requester=" + requesterId);
        AliceMOD.LOGGER.info("[SOVEREIGN_AEGIS] Princess summon transaction opened: requester={} dimension={} tick={}",
                requesterId, level.dimension().location(), server.getTickCount());
        return token;
    }

    /**
     * Commits the newly manifested Actor to the canonical AEGIS journal immediately,
     * rather than leaving the first summon protected only by the next periodic checkpoint.
     * A failed secondary mirror write is reported as DEGRADED but does not undo an
     * already-established Minecraft SavedData Actor.
     */
    public static synchronized boolean completePrincessSummon(UUID token, MinecraftServer server,
            PrincessPresenceSavedData data, SovereignActorRuntime.Snapshot actorMirror,
            boolean actorMirrorPersisted) {
        PrincessSummonAttempt attempt = activePrincessSummon;
        if (attempt == null || token == null || !attempt.token.equals(token)) return false;
        activePrincessSummon = null;
        if (server == null || server != attempt.server || !server.isSameThread()
                || data == null || !data.isPresent() || data.actorId() == null
                || actorMirror == null || !data.actorId().equals(actorMirror.id())
                || actorMirror.presence() != SovereignActorRuntime.Presence.PRESENT
                || !data.dimension().equals(actorMirror.dimension())) {
            set(Module.SUMMON_PIPELINE, Health.FAILED,
                    "Summon transaction did not produce matching SavedData and Actor-runtime identities");
            incident("Princess summon transaction failed identity/presence verification");
            return false;
        }
        SovereignAegisLedger.State accepted = SovereignAegisLedger.capture(data, actorMirror);
        if (accepted == null || !SovereignAegisLedger.isOpen()
                || !SovereignAegisLedger.checkpoint(accepted)) {
            set(Module.PERSISTENCE, Health.DEGRADED,
                    "Princess is present in SavedData/Actor runtime, but immediate AEGIS summon checkpoint failed: "
                            + SovereignAegisLedger.lastFailure());
            set(Module.SUMMON_PIPELINE, Health.DEGRADED,
                    "Summon verified in memory; canonical journal will retry on the normal server audit");
            AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] Princess summon journal commit failed; live Actor retained for bounded recovery: {}",
                    SovereignAegisLedger.lastFailure());
            return false;
        }
        lastGood = accepted;
        lastGoodSequence = SovereignAegisLedger.latestSequence();
        lastDigest = digestState(accepted);
        lastCheckpointTick = server.getTickCount();
        set(Module.PERSISTENCE, SovereignAegisLedger.isSynchronized() ? Health.NORMAL : Health.DEGRADED,
                "Initial Princess manifestation committed: " + SovereignAegisLedger.status());
        set(Module.SUMMON_PIPELINE, actorMirrorPersisted ? Health.NORMAL : Health.DEGRADED,
                "Actor identity=" + accepted.actorId() + ", introTicks=" + accepted.introTicks()
                        + ", command-to-world transaction verified"
                        + (actorMirrorPersisted ? "" : "; independent Actor mirror persistence needs retry"));
        set(Module.PRINCESS_CORE, Health.NORMAL, "PRESENT; summon/intro state is under AEGIS supervision");
        AliceMOD.LOGGER.info("[SOVEREIGN_AEGIS] Princess summon transaction committed: actor={} requester={} requestedDimension={} actualDimension={} tick={} sequence={}",
                accepted.actorId(), attempt.requesterId, attempt.requestedDimension, accepted.dimension(),
                server.getTickCount(), lastGoodSequence);
        return true;
    }

    public static synchronized void abortPrincessSummon(UUID token, String reason) {
        PrincessSummonAttempt attempt = activePrincessSummon;
        if (attempt == null || token == null || !attempt.token.equals(token)) return;
        activePrincessSummon = null;
        String detail = "Summon transaction ended without Actor commit: " + safe(reason);
        set(Module.SUMMON_PIPELINE, Health.DEGRADED, detail);
        AliceMOD.LOGGER.warn("[SOVEREIGN_AEGIS] {} requester={} dimension={} tick={}", detail,
                attempt.requesterId, attempt.requestedDimension, attempt.startedTick);
    }

    /** Startup and periodic audit for the two supported summon command aliases. */
    public static synchronized void observePrincessCommandRegistration(boolean registered, long serverTick) {
        set(Module.COMMAND_REGISTRATION, registered ? Health.NORMAL : Health.DEGRADED,
                registered ? "Both /namelessprincess and /alicemod nameless_princess are installed; tick=" + serverTick
                        : "Princess command alias missing; startup hook will retry registration");
    }

    /**
     * Accepts a state transition only from AliceMOD-owned mutation methods. This updates
     * the in-memory last-authorized snapshot immediately; identity/combat transitions are
     * separately committed, while routine movement/action state is journaled at bounded cadence.
     */
    public static synchronized void acceptAuthorizedMutation(PrincessPresenceSavedData data, String operation) {
        if (data == null || data.actorId() == null
                || net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate
                .shouldBlock("nameless-princess-presence-state", operation)) return;
        if (SovereignAegisLedger.hasTrustedSnapshot()
                && SovereignAegisLedger.latestSequence() > lastGoodSequence) {
            SovereignAegisLedger.State committed = SovereignAegisLedger.latestState();
            if (committed != null) {
                lastGood = committed;
                lastGoodSequence = SovereignAegisLedger.latestSequence();
                lastDigest = digestState(committed);
            }
        }
        SovereignAegisLedger.State accepted = SovereignAegisLedger.capture(data,
                SovereignActorRuntime.get().snapshot());
        if (accepted == null) return;
        if (lastGood != null) {
            if (!lastGood.actorId().equals(accepted.actorId())) {
                boolean newLegitimateActor = "establish".equals(operation) && !lastGood.present() && accepted.present();
                if (!newLegitimateActor) {
                    incident("Refused unauthorized Actor identity replacement during " + operation);
                    set(Module.INTEGRITY, Health.FAILED, lastIncident);
                    return;
                }
            } else {
                if (accepted.logicalTick() < lastGood.logicalTick()
                        || accepted.runtimeTick() < lastGood.runtimeTick()
                        || accepted.encounterIntegrity() > lastGood.encounterIntegrity()
                        || accepted.phase() < lastGood.phase()
                        || (lastGood.defeated() && !accepted.defeated())
                        || (!lastGood.present() && accepted.present() && !"establish".equals(operation))
                        || !authorizedFieldDelta(lastGood, accepted, operation)) {
                    incident("Refused unapproved field mutation or non-reversible rollback during " + operation);
                    set(Module.INTEGRITY, Health.FAILED, lastIncident);
                    return;
                }
            }
        }
        lastGood = accepted;
        lastDigest = digestState(accepted);
        set(Module.PRINCESS_CORE, Health.NORMAL, accepted.present() ? "PRESENT" : "SUSPENDED/ARCHIVED");
        set(Module.COMBAT_STATE, Health.NORMAL, "authorized=" + operation + ", encounterIntegrity="
                + accepted.encounterIntegrity() + ", phase=" + accepted.phase());
    }

    /** Ensures a trusted setter only authorizes the fields that setter is meant to change. */
    private static boolean authorizedFieldDelta(SovereignAegisLedger.State before,
                                                SovereignAegisLedger.State after, String operation) {
        if ("restoreFromExternalActor".equals(operation)) return false; // AEGIS, not the legacy mirror, owns recovery once a journal exists.
        String[] allowed = switch (operation) {
            case "advanceTick" -> new String[]{"logicalTick"};
            case "setTransform" -> new String[]{"x", "y", "z", "yaw", "pitch"};
            case "setAction" -> new String[]{"action", "actionTicks"};
            case "setActionTicks" -> new String[]{"actionTicks"};
            case "setCooldown", "decrementCooldown" -> new String[]{"cooldown"};
            case "setPhase" -> new String[]{"phase"};
            case "consumeBlackArrivalIntroProjection" -> new String[]{"blackArrivalIntro"};
            case "decrementIntroTicks" -> new String[]{"introTicks", "blackArrivalIntro"};
            case "setTerrainCursor" -> new String[]{"terrainCursor"};
            case "setProjectileCursor" -> new String[]{"projectileCursor"};
            case "setTargetId" -> new String[]{"targetId"};
            case "setPitch" -> new String[]{"pitch"};
            case "setYaw" -> new String[]{"yaw"};
            case "advanceDefeatTick" -> new String[]{"defeatTicks"};
            case "registerTower" -> new String[]{"towerPositions", "nextTowerTick"};
            case "deferTowerSpawn" -> new String[]{"nextTowerTick"};
            case "archive" -> new String[]{"present", "targetId", "towerPositions", "nextTowerTick", "action", "actionTicks", "introTicks"};
            case "markDirtyNow" -> new String[]{};
            default -> new String[0];
        };
        if ("setPhase".equals(operation) && after.phase() < before.phase()) return false;
        if ("decrementCooldown".equals(operation) && after.cooldown() > before.cooldown()) return false;
        if ("decrementIntroTicks".equals(operation) && after.introTicks() > before.introTicks()) return false;
        if ("advanceDefeatTick".equals(operation) && after.defeatTicks() < before.defeatTicks()) return false;
        return sameExcept(before, after, allowed);
    }

    private static boolean sameExcept(SovereignAegisLedger.State a, SovereignAegisLedger.State b, String... ignoredFields) {
        java.util.Set<String> ignored = java.util.Set.of(ignoredFields);
        return a.actorId().equals(b.actorId())
                && (ignored.contains("present") || a.present() == b.present())
                && (ignored.contains("defeated") || a.defeated() == b.defeated())
                && (ignored.contains("dimension") || a.dimension().equals(b.dimension()))
                && (ignored.contains("x") || Double.compare(a.x(), b.x()) == 0)
                && (ignored.contains("y") || Double.compare(a.y(), b.y()) == 0)
                && (ignored.contains("z") || Double.compare(a.z(), b.z()) == 0)
                && (ignored.contains("origin") || (Double.compare(a.originX(), b.originX()) == 0
                    && Double.compare(a.originY(), b.originY()) == 0 && Double.compare(a.originZ(), b.originZ()) == 0))
                && (ignored.contains("yaw") || Float.compare(a.yaw(), b.yaw()) == 0)
                && (ignored.contains("pitch") || Float.compare(a.pitch(), b.pitch()) == 0)
                && (ignored.contains("logicalTick") || a.logicalTick() == b.logicalTick())
                && (ignored.contains("runtimeTick") || a.runtimeTick() == b.runtimeTick())
                && (ignored.contains("encounterIntegrity") || a.encounterIntegrity() == b.encounterIntegrity())
                && (ignored.contains("defeatTicks") || a.defeatTicks() == b.defeatTicks())
                && (ignored.contains("action") || a.action() == b.action())
                && (ignored.contains("actionTicks") || a.actionTicks() == b.actionTicks())
                && (ignored.contains("introTicks") || a.introTicks() == b.introTicks())
                && (ignored.contains("cooldown") || a.cooldown() == b.cooldown())
                && (ignored.contains("phase") || a.phase() == b.phase())
                && (ignored.contains("terrainCursor") || a.terrainCursor() == b.terrainCursor())
                && (ignored.contains("projectileCursor") || a.projectileCursor() == b.projectileCursor())
                && (ignored.contains("targetId") || java.util.Objects.equals(a.targetId(), b.targetId()))
                && (ignored.contains("finalBlowPlayer") || java.util.Objects.equals(a.finalBlowPlayer(), b.finalBlowPlayer()))
                && (ignored.contains("blackArrivalIntro") || a.blackArrivalIntro() == b.blackArrivalIntro())
                && (ignored.contains("blackArrivalIntroConsumed") || a.blackArrivalIntroConsumed() == b.blackArrivalIntroConsumed())
                && (ignored.contains("nextTowerTick") || a.nextTowerTick() == b.nextTowerTick())
                && (ignored.contains("towerPositions") || a.towerPositions().equals(b.towerPositions()));
    }

    /** The pure Actor clock advances every live server tick; mirror it without disk I/O. */
    public static synchronized void acceptActorClock(SovereignActorRuntime.Snapshot actor) {
        if (actor == null || lastGood == null || !lastGood.actorId().equals(actor.id())) return;
        if (actor.runtimeTick() < lastGood.runtimeTick()) return;
        lastGood = lastGood.withRuntimeTick(actor.runtimeTick());
        lastDigest = digestState(lastGood);
    }

    /** Read-only comparison of JVM-startup Agent fingerprints; never changes loaded classes. */
    private static synchronized void auditAgentClassFingerprints() {
        if (!SovereignAegisAgent.isActive()) return;
        Map<String, String> mismatches = SovereignAegisTransformer.compareWithManifest();
        if (!mismatches.isEmpty()) {
            runtimeIntegrityTampered = true;
            set(Module.JAVA_AGENT, Health.FAILED, "AliceMOD class bytecode differs from packaged manifest: " + mismatches);
            set(Module.INTEGRITY, Health.FAILED, "Startup Agent observed AliceMOD class fingerprint mismatch");
            incident("Startup Agent observed modified AliceMOD class bytes: " + mismatches);
        }
    }

    /** Sovereign-blade combat progress is not accepted unless the canonical world journal commits it. */
    public static synchronized boolean commitAuthorizedCombatImpact(PrincessPresenceSavedData data,
                                                                      long previousIntegrity, String operation) {
        if (data == null || data.actorId() == null || runtimeIntegrityTampered
                || net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate
                .shouldBlock("nameless-princess-combat", operation)) return false;
        if (!SovereignAegisLedger.isOpen()) {
            set(Module.PERSISTENCE, Health.DEGRADED, "Combat progress held: canonical world journal is not open");
            return false;
        }
        SovereignActorRuntime.Snapshot actor = SovereignActorRuntime.get().snapshot();
        SovereignAegisLedger.State accepted = SovereignAegisLedger.capture(data, actor);
        if (accepted == null || !accepted.present() || accepted.encounterIntegrity() > previousIntegrity) return false;
        if (!SovereignAegisLedger.checkpoint(accepted)) {
            set(Module.PERSISTENCE, Health.DEGRADED, "Combat progress rolled back because the canonical journal did not commit: "
                    + SovereignAegisLedger.lastFailure());
            return false;
        }
        lastGood = accepted;
        lastGoodSequence = SovereignAegisLedger.latestSequence();
        lastDigest = digestState(accepted);
        set(Module.PERSISTENCE, SovereignAegisLedger.isSynchronized() ? Health.NORMAL : Health.DEGRADED,
                "Critical combat transition committed to canonical journal; " + SovereignAegisLedger.status());
        set(Module.COMBAT_STATE, Health.NORMAL, "authorized sovereign-blade impact; encounterIntegrity="
                + accepted.encounterIntegrity() + ", defeated=" + accepted.defeated());
        return true;
    }

    private static boolean isNormalIntegratedServerIdleWait(Thread thread) {
        if (!integratedServer || thread == null || thread.getState() != Thread.State.TIMED_WAITING) return false;
        boolean eventLoopWait = false;
        boolean serverLoop = false;
        for (StackTraceElement frame : thread.getStackTrace()) {
            String owner = frame.getClassName();
            if (owner.equals("net.minecraft.util.thread.BlockableEventLoop")) eventLoopWait = true;
            if (owner.equals("net.minecraft.server.MinecraftServer")) serverLoop = true;
        }
        return eventLoopWait && serverLoop;
    }

    private static synchronized void startWatchdog() {
        if (watchdog != null && !watchdog.isShutdown()) return;
        ThreadFactory factory = task -> {
            Thread thread = new Thread(task, "AliceMOD-Sovereign-Aegis-Watchdog");
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((ignored, failure) ->
                    AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] watchdog thread failed", failure));
            return thread;
        };
        watchdog = Executors.newSingleThreadScheduledExecutor(factory);
        watchdog.scheduleAtFixedRate(() -> {
            if (!serverActive) return;
            long heartbeat = lastServerHeartbeatNanos;
            if (heartbeat == 0L || System.nanoTime() - heartbeat < TimeUnit.SECONDS.toNanos(5L)) return;
            Thread stalledThread = serverThread;
            if (isNormalIntegratedServerIdleWait(stalledThread)) {
                // Integrated singleplayer legitimately parks its server loop while the
                // local world is paused. Refresh only the watchdog clock; never mutate
                // Minecraft state from this thread and never suppress dedicated-server stalls.
                lastServerHeartbeatNanos = System.nanoTime();
                return;
            }
            if (SERVER_STALL_REPORTED.compareAndSet(false, true)) {
                String detail = "Server tick stalled for >5s near tick " + lastServerHeartbeatTick
                        + "; no off-thread world/Actor mutation attempted";
                set(Module.FORGE_ADAPTER, Health.DEGRADED, detail);
                set(Module.ACTOR_RUNTIME, Health.DEGRADED, detail);
                AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] {}", detail);

                // Capture the actual Server thread stack from this watchdog thread.
                // Thread.getStackTrace() is read-only and does not touch Minecraft world state.
                if (stalledThread == null) {
                    AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] Server thread reference unavailable; stack capture skipped");
                } else {
                    StackTraceElement[] frames = stalledThread.getStackTrace();
                    StringBuilder stack = new StringBuilder(2048);
                    int limit = Math.min(frames.length, 64);
                    for (int i = 0; i < limit; i++) {
                        stack.append("\n\tat ").append(frames[i]);
                    }
                    if (frames.length > limit) stack.append("\n\t... ").append(frames.length - limit).append(" more");
                    AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] stalled server thread name={} state={} frames={} stack:{}",
                            stalledThread.getName(), stalledThread.getState(), frames.length,
                            stack.length() == 0 ? " <empty>" : stack);
                }
            }
        }, 2L, 2L, TimeUnit.SECONDS);
    }

    public static synchronized void ledgerOpened(boolean ready) {
        if (ready && SovereignAegisLedger.hasTrustedSnapshot()) {
            SovereignAegisLedger.State baseline = SovereignAegisLedger.latestState();
            lastGood = baseline;
            lastDigest = digestState(baseline);
            lastGoodSequence = SovereignAegisLedger.latestSequence();
            if (!SovereignAegisLedger.isSynchronized()) {
                // The selected primary or clean mirror is checksum-valid. Replicate it
                // before the first Actor tick, while retaining degraded status if that fails.
                boolean repaired = SovereignAegisLedger.checkpoint(baseline);
                lastGoodSequence = SovereignAegisLedger.latestSequence();
                if (repaired && SovereignAegisLedger.isSynchronized()) {
                    set(Module.PERSISTENCE, Health.NORMAL, "Previously verified ledger copy replicated before first tick");
                    set(Module.RECOVERY, Health.NORMAL, "Primary/mirror repaired from the last committed snapshot");
                } else {
                    set(Module.PERSISTENCE, Health.DEGRADED, SovereignAegisLedger.status());
                    set(Module.RECOVERY, Health.DEGRADED, "Verified snapshot available; mirror repair pending");
                }
            } else {
                set(Module.PERSISTENCE, Health.NORMAL, SovereignAegisLedger.status());
                set(Module.RECOVERY, Health.NORMAL, "Dual-location ledger synchronized");
            }
        } else if (ready && SovereignAegisLedger.isSynchronized()) {
            set(Module.PERSISTENCE, Health.NORMAL, "Empty synchronized ledgers; first Actor checkpoint will establish the commit chain");
            set(Module.RECOVERY, Health.NORMAL, "Initial world bootstrap permitted");
        } else {
            set(Module.PERSISTENCE, Health.DEGRADED, SovereignAegisLedger.status());
            set(Module.RECOVERY, Health.DEGRADED, "Conflicting/corrupt copies will not be overwritten or used for automatic restore");
        }
    }

    public static synchronized boolean recoverIfUnambiguous(PrincessPresenceSavedData data,
                                                              SovereignActorRuntime runtime) {
        if (data == null || runtime == null || !SovereignAegisLedger.hasTrustedSnapshot()) return false;
        SovereignAegisLedger.State trusted = SovereignAegisLedger.latestState();
        if (trusted == null || trusted.actorId() == null) return false;
        SovereignActorRuntime.Snapshot actor = runtime.snapshot();

        // The most recent verified AEGIS transition is authoritative only when the live
        // world record has lost its identity, has rolled backward, or contradicts a
        // committed archive/defeat transition. A newer, internally consistent SavedData
        // record is never overwritten by an older checkpoint.
        boolean sameIdentity = trusted.actorId().equals(data.actorId());
        boolean hasIdentity = data.actorId() != null;
        boolean corruptedIdentity = trusted.present() && data.isPresent() && hasIdentity && !sameIdentity;
        boolean lostIdentity = trusted.present() && (!hasIdentity || (!data.isPresent() && sameIdentity));
        boolean resurrectedArchive = !trusted.present() && data.isPresent() && sameIdentity;
        boolean rolledBackCombat = sameIdentity && (data.encounterIntegrity() > trusted.encounterIntegrity()
                || data.phase() < trusted.phase()
                || (trusted.defeated() && !data.isDefeated())
                || data.logicalTick() < trusted.logicalTick());

        if (corruptedIdentity || lostIdentity || resurrectedArchive || rolledBackCombat) {
            return restoreCanonical(data, runtime, trusted,
                    corruptedIdentity ? "Unexpected Actor identity replacement" :
                    lostIdentity ? "SavedData presence/identity loss" :
                    resurrectedArchive ? "Archived Princess state was reactivated" :
                    "Combat/logical state rollback");
        }

        // SavedData is the live canonical record. If only the auxiliary Actor mirror
        // disappeared or diverged, rebuild it from the current SavedData without rolling
        // the world state back to the older journal checkpoint.
        if (data.isPresent() && data.actorId() != null
                && (actor == null || !data.actorId().equals(actor.id())
                || actor.presence() != SovereignActorRuntime.Presence.PRESENT)) {
            SovereignActorRuntime.Snapshot rebuilt = snapshotFromSavedData(data,
                    Math.max(trusted.runtimeTick(), actor == null ? 0L : actor.runtimeTick()));
            if (runtime.restoreFromAegis(rebuilt) && runtime.persistNow()) {
                set(Module.RECOVERY, Health.NORMAL, "Actor mirror repaired from current canonical SavedData");
                return true;
            }
            set(Module.RECOVERY, Health.DEGRADED, "Actor mirror repair failed: " + runtime.lastFailure());
        } else if (!data.isPresent() && data.actorId() != null && actor != null
                && actor.presence() == SovereignActorRuntime.Presence.PRESENT
                && data.actorId().equals(actor.id())) {
            SovereignActorRuntime.Snapshot suspended = actor.withPresence(SovereignActorRuntime.Presence.SUSPENDED);
            if (runtime.restoreFromAegis(suspended)) runtime.persistNow();
        }
        lastGood = trusted;
        lastGoodSequence = SovereignAegisLedger.latestSequence();
        lastDigest = digestState(trusted);
        return false;
    }

    /** Runs on the server thread. Repairs only from the last dual-store-verified commit. */
    private static boolean restoreCanonical(PrincessPresenceSavedData data, SovereignActorRuntime runtime,
                                            SovereignAegisLedger.State trusted, String reason) {
        set(Module.RECOVERY, Health.RECOVERING, reason);
        try {
            if (!data.reconcileFromAegis(trusted)) {
                set(Module.RECOVERY, Health.DEGRADED, "Canonical SavedData rejected AEGIS reconciliation");
                return false;
            }
            if (!runtime.restoreFromAegis(trusted.toActorSnapshot())) {
                set(Module.RECOVERY, Health.DEGRADED, "Actor runtime rejected AEGIS reconciliation");
                return false;
            }
            data.markDirtyNow();
            if (!runtime.persistNow()) {
                set(Module.RECOVERY, Health.DEGRADED, "SavedData repaired; Actor mirror persistence failed: " + runtime.lastFailure());
                return true;
            }
            lastGood = trusted;
            lastGoodSequence = SovereignAegisLedger.latestSequence();
            lastDigest = digestState(trusted);
            incident("Recovered canonical Princess state from verified ledger: " + reason);
            set(Module.RECOVERY, Health.NORMAL, "Canonical SavedData and Actor mirror reconciled from verified AEGIS journal commit");
            return true;
        } catch (Throwable failure) {
            set(Module.RECOVERY, Health.FAILED, failure.getClass().getSimpleName());
            AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] Canonical state repair failed; no destructive fallback was attempted", failure);
            return false;
        }
    }

    private static SovereignActorRuntime.Snapshot snapshotFromSavedData(PrincessPresenceSavedData data, long runtimeTick) {
        return new SovereignActorRuntime.Snapshot(data.actorId(),
                data.isPresent() ? SovereignActorRuntime.Presence.PRESENT : SovereignActorRuntime.Presence.SUSPENDED,
                data.dimension(), data.x(), data.y(), data.z(), data.yaw(), data.pitch(), data.logicalTick(),
                Math.max(0L, runtimeTick), data.action(), data.actionTicks(), data.introTicks(), data.cooldown(),
                data.phase(), data.terrainCursor(), data.projectileCursor(), data.targetId());
    }

    public static synchronized void observe(PrincessPresenceSavedData data,
                                             SovereignActorRuntime.Snapshot runtimeSnapshot,
                                             long serverTick) {
        if (data == null) return;
        auditAgentClassFingerprints();

        // Actor.suspend() writes its archive marker before SavedData is archived. Adopt
        // that newer committed sequence so a legitimate archive is never resurrected.
        if (SovereignAegisLedger.hasTrustedSnapshot()
                && SovereignAegisLedger.latestSequence() > lastGoodSequence) {
            SovereignAegisLedger.State committed = SovereignAegisLedger.latestState();
            if (committed != null) {
                lastGood = committed;
                lastGoodSequence = SovereignAegisLedger.latestSequence();
                lastDigest = digestState(committed);
            }
        }

        // If a foreign path cleared the canonical identity while a committed Princess is
        // still present, repair immediately on the server thread (not on the watchdog thread).
        if (data.actorId() == null && lastGood != null && lastGood.present()) {
            restoreCanonical(data, SovereignActorRuntime.get(), lastGood, "Actor identity removed while committed presence remained");
        }
        if (data.actorId() == null) return;

        SovereignActorRuntime runtime = SovereignActorRuntime.get();
        SovereignActorRuntime.Snapshot currentRuntime = runtimeSnapshot != null ? runtimeSnapshot : runtime.snapshot();
        SovereignAegisLedger.State state = SovereignAegisLedger.capture(data, currentRuntime);
        if (state == null) return;

        if (lastGood != null && lastGood.actorId().equals(state.actorId())) {
            boolean rollback = state.logicalTick() < lastGood.logicalTick()
                    || state.runtimeTick() < lastGood.runtimeTick()
                    || state.encounterIntegrity() != lastGood.encounterIntegrity()
                    || state.phase() < lastGood.phase()
                    || (lastGood.defeated() && (!state.defeated() || state.defeatTicks() < lastGood.defeatTicks()))
                    || (!lastGood.present() && state.present());
            boolean unapprovedMutation = !digestState(state).equals(lastDigest);
            if (rollback || unapprovedMutation) {
                restoreCanonical(data, runtime, lastGood, rollback
                        ? "Monotonic identity/combat/presence rollback"
                        : "State changed without an AliceMOD-authorized mutation");
                return;
            }
        } else if (lastGood != null && lastGood.present() && state.present()
                && !lastGood.actorId().equals(state.actorId())) {
            restoreCanonical(data, runtime, lastGood, "Unexpected Princess Actor replacement while previous identity was live");
            return;
        }

        // Runtime stoppage or an overwritten Actor mirror is healed from the current
        // canonical SavedData. The Actor remains pure data and is never made a LivingEntity.
        if (data.isPresent() && (currentRuntime == null || !data.actorId().equals(currentRuntime.id())
                || currentRuntime.presence() != SovereignActorRuntime.Presence.PRESENT)) {
            long safeClock = Math.max(lastGood == null ? 0L : lastGood.runtimeTick(),
                    currentRuntime == null ? 0L : currentRuntime.runtimeTick());
            SovereignActorRuntime.Snapshot rebuilt = snapshotFromSavedData(data, safeClock);
            if (!runtime.restoreFromAegis(rebuilt)) {
                set(Module.ACTOR_RUNTIME, Health.DEGRADED, "Actor mirror repair was blocked");
                return;
            }
            runtime.persistNow();
            currentRuntime = rebuilt;
            state = SovereignAegisLedger.capture(data, currentRuntime);
            if (state == null) return;
            set(Module.RECOVERY, Health.NORMAL, "Actor execution mirror restored from current Princess record");
        }

        String digest = digestState(state);
        long nativeFingerprint = SovereignAegisNative.fingerprint(digest.getBytes(StandardCharsets.UTF_8));
        if (nativeFingerprint == 0L) {
            set(Module.NATIVE_ENGINE, Health.DEGRADED, "Native fingerprint unavailable; Java fallback remains active");
        }

        // Audit/repair on a 5-tick cadence, but force durable dual-location checkpoints
        // only once per second to keep disk I/O bounded.
        boolean checkpointDue = lastCheckpointTick == Long.MIN_VALUE || serverTick - lastCheckpointTick >= 20L;
        if (!checkpointDue) {
            set(Module.INTEGRITY, Health.NORMAL, "live state checked; next durable checkpoint in "
                    + Math.max(0L, 20L - (serverTick - lastCheckpointTick)) + " ticks");
            return;
        }
        if (SovereignAegisLedger.checkpoint(state)) {
            lastGood = state;
            lastGoodSequence = SovereignAegisLedger.latestSequence();
            lastDigest = digest;
            lastCheckpointTick = serverTick;
            set(Module.PERSISTENCE, SovereignAegisLedger.isSynchronized() ? Health.NORMAL : Health.DEGRADED,
                    SovereignAegisLedger.status());
            set(Module.INTEGRITY, Health.NORMAL, "last SHA-256=" + digest.substring(0, 16));
            set(Module.ACTOR_RUNTIME, Health.NORMAL, "Actor and canonical presence are synchronized");
            set(Module.PRINCESS_CORE, Health.NORMAL, state.present() ? "PRESENT" : "SUSPENDED/ARCHIVED");
            set(Module.SUMMON_PIPELINE, Health.NORMAL, state.present()
                    ? (state.introTicks() > 0
                        ? "Manifestation intro protected; remainingTicks=" + state.introTicks() + ", actor=" + state.actorId()
                        : "Manifested Actor lifecycle protected; actor=" + state.actorId())
                    : "No active manifestation; summon command remains guarded");
            set(Module.COMBAT_STATE, Health.NORMAL, "encounterIntegrity=" + state.encounterIntegrity()
                    + ", defeated=" + state.defeated() + ", phase=" + state.phase() + ", action=" + state.action());
        } else {
            set(Module.PERSISTENCE, Health.DEGRADED, SovereignAegisLedger.lastFailure());
            set(Module.INTEGRITY, Health.DEGRADED, "Canonical primary journal commit was not accepted");
        }
    }

    public static void checkpointShutdown(PrincessPresenceSavedData data, SovereignActorRuntime.Snapshot snapshot) {
        if (data == null || snapshot == null || data.actorId() == null || !data.actorId().equals(snapshot.id())) return;
        SovereignAegisLedger.State state = SovereignAegisLedger.capture(data, snapshot);
        if (state != null && !SovereignAegisLedger.checkpoint(state)) {
            set(Module.PERSISTENCE, Health.DEGRADED, "Shutdown checkpoint failed: " + SovereignAegisLedger.lastFailure());
        } else if (state != null) {
            lastGood = state;
            lastGoodSequence = SovereignAegisLedger.latestSequence();
            lastDigest = digestState(state);
            set(Module.PERSISTENCE, SovereignAegisLedger.isSynchronized() ? Health.NORMAL : Health.DEGRADED,
                    "Shutdown journal checkpoint: " + SovereignAegisLedger.status());
        }
    }

    public static List<String> statusLines() {
        ArrayList<String> lines = new ArrayList<>();
        lines.add("SOVEREIGN AEGIS — Independent Sovereign Existence and Combat Defense Engine");
        synchronized (SovereignAegisEngine.class) {
            for (Module module : Module.values()) {
                Status value = STATUS.getOrDefault(module, new Status(Health.UNAVAILABLE, "not initialized", 0L));
                lines.add(module.name() + "=" + value.health + " — " + value.detail);
            }
        }
        lines.add("ledger=" + SovereignAegisLedger.status());
        lines.add("dynamicAgent=REMOVED, native=" + SovereignAegisNative.status()
                + ", manifest=" + SovereignAegisRuntimeIntegrity.manifestState()
                + ", lastCheckpointTick=" + lastCheckpointTick);
        lines.addAll(net.teramods.alicemod.sovereign.bridge.AliceResilienceManager.statusLines());
        if (!lastIncident.isBlank()) lines.add("lastIncident=" + lastIncident);
        return List.copyOf(lines);
    }

    public static String lastDigest() { return lastDigest; }

    private static synchronized void set(Module module, Health health, String detail) {
        STATUS.put(module, new Status(health, safe(detail), System.currentTimeMillis()));
    }
    private static void incident(String message) {
        lastIncident = Instant.now() + " " + message;
        AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] {}", lastIncident);
    }
    private static boolean classAvailable(String name) {
        try { Class.forName(name, false, SovereignAegisEngine.class.getClassLoader()); return true; }
        catch (Throwable ignored) { return false; }
    }
    private static String digestState(SovereignAegisLedger.State state) {
        String material = state.actorId() + "|" + state.present() + "|" + state.defeated() + "|" + state.dimension()
                + "|" + state.x() + "," + state.y() + "," + state.z()
                + "|origin=" + state.originX() + "," + state.originY() + "," + state.originZ()
                + "|rotation=" + state.yaw() + "," + state.pitch()
                + "|ticks=" + state.logicalTick() + "," + state.runtimeTick()
                + "|combat=" + state.encounterIntegrity() + "," + state.defeatTicks()
                + "|action=" + state.action() + ":" + state.actionTicks() + ":" + state.introTicks()
                + "|phase=" + state.phase() + "|cooldown=" + state.cooldown()
                + "|cursors=" + state.terrainCursor() + "," + state.projectileCursor()
                + "|target=" + state.targetId() + "|finalBlow=" + state.finalBlowPlayer()
                + "|intro=" + state.blackArrivalIntro() + "," + state.blackArrivalIntroConsumed()
                + "|towerTick=" + state.nextTowerTick() + "|towers=" + state.towerPositions();
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(material.getBytes(StandardCharsets.UTF_8))); }
        catch (Throwable impossible) { return "sha256-unavailable"; }
    }

    private static String safe(String value) {
        if (value == null) return "unknown";
        String clean = value.replace('\n', ' ').replace('\r', ' ');
        return clean.length() > 220 ? clean.substring(0, 220) : clean;
    }
}
