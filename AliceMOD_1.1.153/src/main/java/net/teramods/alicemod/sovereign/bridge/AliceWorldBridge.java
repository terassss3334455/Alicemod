package net.teramods.alicemod.sovereign.bridge;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.teramods.alicemod.uecs.persistence.UecsJournalSavedData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * Server-thread submission bridge for the Nameless Princess' committed logical state.
 * It deliberately does not create or project a normal Princess Entity: the canonical
 * existence record remains PrincessPresenceSavedData and Minecraft mutations are applied
 * only by the server thread. A stage is not reported as VERIFIED until its supplied
 * post-application predicate observes the requested state.
 */
public final class AliceWorldBridge {
    public enum Stage {
        EXECUTED, COMMITTED, SUBMITTED, ACCEPTED, APPLIED, VERIFIED,
        REJECTED, FAILED, ROLLED_BACK, PENDING_RETRY
    }

    public record Result(UUID operationId, Stage stage, boolean verified, String detail) { }

    private static final AtomicLong SUBMITTED = new AtomicLong();
    private static final AtomicLong VERIFIED = new AtomicLong();
    private static final AtomicLong REJECTED = new AtomicLong();
    private static final AtomicLong FAILED = new AtomicLong();
    private static final AtomicLong PENDING = new AtomicLong();
    private static final Map<String, String> VERIFIED_FINGERPRINTS = new ConcurrentHashMap<>();
    private static final Map<String, PendingOperation> PENDING_OPERATIONS = new ConcurrentHashMap<>();
    private static volatile String lastFailure = "";

    private record PendingOperation(UUID operationId, String fingerprint, UUID actorId,
                                     String dimension, String operationKind, long stateVersion) { }

    private AliceWorldBridge() { }

    public static Result execute(MinecraftServer server, UUID actorId, String dimension,
                                 String operationKind, long stateVersion, String detail,
                                 BooleanSupplier receiverAccepts, Runnable apply,
                                 BooleanSupplier verifyApplied) {
        if (server == null || operationKind == null || operationKind.isBlank()
                || apply == null || verifyApplied == null) {
            return failWithoutJournal(null, Stage.REJECTED, "invalid-operation-request");
        }
        if (!server.isSameThread()) {
            return failWithoutJournal(null, Stage.REJECTED, "server-thread-required");
        }

        return executeWithId(UUID.randomUUID(), false, server, actorId, dimension, operationKind,
                stateVersion, detail, receiverAccepts, apply, verifyApplied);
    }

    private static Result executeWithId(UUID operationId, boolean retry, MinecraftServer server, UUID actorId,
                                        String dimension, String operationKind, long stateVersion, String detail,
                                        BooleanSupplier receiverAccepts, Runnable apply, BooleanSupplier verifyApplied) {
        if (server == null || operationKind == null || operationKind.isBlank()
                || apply == null || verifyApplied == null) {
            return failWithoutJournal(operationId, Stage.REJECTED, "invalid-operation-request");
        }
        if (!server.isSameThread()) {
            return failWithoutJournal(operationId, Stage.REJECTED, "server-thread-required");
        }
        UecsJournalSavedData journal = null;
        String journalFailure = "";
        try {
            journal = UecsJournalSavedData.get(server);
            if (journal == null) journalFailure = "world-journal-unavailable";
            else if (journal.activeWorldOperationCountPublic() >= 128 && !retry) {
                journalFailure = "world-bridge-active-capacity-reached";
            }
        } catch (Throwable failure) {
            journalFailure = "journal-access:" + describe(failure);
        }
        boolean journalAvailable = journal != null && journalFailure.isEmpty();
        long gameTick = server.getTickCount();
        String worldId = worldId(server);
        String safeDimension = clean(dimension, 128);
        String safeKind = clean(operationKind, 96);
        String safeDetail = clean(detail, 256);
        SUBMITTED.incrementAndGet();
        if (!journalAvailable) lastFailure = journalFailure;

        if (!retry && journalAvailable && !record(journal, operationId, Stage.EXECUTED, safeKind, actorId, worldId,
                safeDimension, stateVersion, gameTick, "result-prepared")) {
            journalAvailable = false;
            journalFailure = "could-not-record-executed-stage";
            lastFailure = journalFailure;
        }
        if (!retry && journalAvailable && !record(journal, operationId, Stage.COMMITTED, safeKind, actorId, worldId,
                safeDimension, stateVersion, gameTick, "logical-result-committed")) {
            journalAvailable = false;
            journalFailure = "could-not-record-commit-stage";
            lastFailure = journalFailure;
        }
        if (journalAvailable && !record(journal, operationId, Stage.SUBMITTED, safeKind, actorId, worldId,
                safeDimension, stateVersion, gameTick, safeDetail)) {
            journalAvailable = false;
            journalFailure = "could-not-record-submit-stage";
            lastFailure = journalFailure;
        }

        boolean applied = false;
        try {
            if (receiverAccepts != null && !receiverAccepts.getAsBoolean()) {
                if (journalAvailable) record(journal, operationId, Stage.REJECTED, safeKind, actorId, worldId,
                        safeDimension, stateVersion, gameTick, "receiver-rejected");
                REJECTED.incrementAndGet();
                return new Result(operationId, Stage.REJECTED, false, "receiver-rejected");
            }
            if (journalAvailable && !record(journal, operationId, Stage.ACCEPTED, safeKind, actorId, worldId,
                    safeDimension, stateVersion, gameTick, "receiver-accepted")) {
                journalAvailable = false;
                journalFailure = "could-not-record-accepted-stage";
                lastFailure = journalFailure;
            }

            // The journal is diagnostic/persistent state, not a reason to disable the live
            // server-authoritative feature. Continue applying on the main thread if it is degraded.
            apply.run();
            applied = true;
            boolean persistedApplied = !journalAvailable || record(journal, operationId, Stage.APPLIED,
                    safeKind, actorId, worldId, safeDimension, stateVersion, gameTick, "apply-callback-returned");
            if (!persistedApplied) {
                journalAvailable = false;
                journalFailure = "could-not-record-applied-stage";
                lastFailure = journalFailure;
            }

            boolean isApplied;
            try {
                isApplied = verifyApplied.getAsBoolean();
            } catch (Throwable verificationFailure) {
                String verificationDetail = "post-application-validation-exception:" + describe(verificationFailure);
                if (journalAvailable) record(journal, operationId, Stage.PENDING_RETRY, safeKind, actorId,
                        worldId, safeDimension, stateVersion, gameTick, verificationDetail);
                PENDING.incrementAndGet();
                lastFailure = verificationDetail;
                if (verificationFailure instanceof VirtualMachineError error) throw error;
                if (verificationFailure instanceof ThreadDeath death) throw death;
                return new Result(operationId, Stage.PENDING_RETRY, false, verificationDetail);
            }
            if (isApplied) {
                boolean persistedVerified = journalAvailable && record(journal, operationId, Stage.VERIFIED,
                        safeKind, actorId, worldId, safeDimension, stateVersion, gameTick,
                        "post-application-state-matched");
                VERIFIED.incrementAndGet();
                if (persistedVerified) {
                    lastFailure = "";
                    return new Result(operationId, Stage.VERIFIED, true, "verified");
                }
                lastFailure = "state-verified-but-operation-journal-unavailable:" + journalFailure;
                return new Result(operationId, Stage.VERIFIED, true, "verified-in-world; journal-degraded=" + journalFailure);
            }
            if (journalAvailable) record(journal, operationId, Stage.PENDING_RETRY, safeKind, actorId,
                    worldId, safeDimension, stateVersion, gameTick, "application-not-yet-observable");
            PENDING.incrementAndGet();
            lastFailure = journalFailure.isEmpty() ? "application-not-yet-observable" : journalFailure;
            return new Result(operationId, Stage.PENDING_RETRY, false, lastFailure);
        } catch (Throwable failure) {
            lastFailure = describe(failure);
            if (failure instanceof VirtualMachineError error) throw error;
            if (failure instanceof ThreadDeath death) throw death;
            if (applied) {
                if (journalAvailable) record(journal, operationId, Stage.PENDING_RETRY, safeKind, actorId,
                        worldId, safeDimension, stateVersion, gameTick, "post-application-verification-interrupted:" + lastFailure);
                PENDING.incrementAndGet();
                return new Result(operationId, Stage.PENDING_RETRY, false, "post-application-verification-interrupted:" + lastFailure);
            }
            if (journalAvailable) record(journal, operationId, Stage.FAILED, safeKind, actorId, worldId,
                    safeDimension, stateVersion, gameTick, "receiver-or-application-exception:" + lastFailure);
            FAILED.incrementAndGet();
            return new Result(operationId, Stage.FAILED, false, lastFailure);
        }
    }

    /**
     * Runs a server-thread bridge operation only when its desired state differs from the last verified state.
     * The apply callback must be an idempotent state assignment (for example publishing a snapshot or updating
     * a BossBar), never a one-shot attack, sound, drop, or other non-repeatable side effect.
     */
    public static Result executeIfChanged(MinecraftServer server, UUID actorId, String dimension,
                                          String operationKind, long stateVersion, String fingerprint,
                                          String detail, BooleanSupplier receiverAccepts, Runnable apply,
                                          BooleanSupplier verifyApplied) {
        if (server == null) return failWithoutJournal(null, Stage.REJECTED, "invalid-operation-request");
        if (!server.isSameThread()) return failWithoutJournal(null, Stage.REJECTED, "server-thread-required");
        String key = (actorId == null ? "global" : actorId.toString()) + "|" + clean(operationKind, 96)
                + "|" + clean(dimension, 128);
        String desired = fingerprint == null ? "" : fingerprint;
        if (desired.equals(VERIFIED_FINGERPRINTS.get(key))) {
            try {
                if (verifyApplied != null && verifyApplied.getAsBoolean()) {
                    PendingOperation stalePending = PENDING_OPERATIONS.remove(key);
                    boolean finalized = true;
                    if (stalePending != null) {
                        UecsJournalSavedData journal = UecsJournalSavedData.get(server);
                        finalized = journal != null && record(journal, stalePending.operationId(), Stage.ROLLED_BACK,
                                stalePending.operationKind(), stalePending.actorId(), worldId(server),
                                stalePending.dimension(), stalePending.stateVersion(), server.getTickCount(),
                                "superseded-by-current-verified-state");
                    }
                    lastFailure = finalized ? "" : "verified-state-but-pending-journal-finalization-unavailable";
                    return new Result(null, Stage.VERIFIED, true, "unchanged-state-reverified");
                }
            } catch (Throwable verificationFailure) {
                lastFailure = "cached-state-verification-failed:" + describe(verificationFailure);
            }
        }

        PendingOperation pending = PENDING_OPERATIONS.get(key);
        if (pending != null && pending.fingerprint().equals(desired)) {
            try {
                if (verifyApplied != null && verifyApplied.getAsBoolean()) {
                    UecsJournalSavedData journal = UecsJournalSavedData.get(server);
                    boolean recorded = journal != null && record(journal, pending.operationId(), Stage.VERIFIED,
                            pending.operationKind(), pending.actorId(), worldId(server), pending.dimension(),
                            pending.stateVersion(), server.getTickCount(), "pending-operation-verified-without-replay");
                    PENDING_OPERATIONS.remove(key, pending);
                    VERIFIED_FINGERPRINTS.put(key, desired);
                    VERIFIED.incrementAndGet();
                    lastFailure = recorded ? "" : "pending-readback-verified-but-journal-unavailable";
                    settlePersistedSupersededOperations(server, actorId, operationKind, pending.operationId());
                    return new Result(pending.operationId(), Stage.VERIFIED, true,
                            "pending-operation-verified-without-replay");
                }
            } catch (Throwable verificationFailure) {
                lastFailure = "pending-readback-failed:" + describe(verificationFailure);
            }
        }
        if (pending != null && !pending.fingerprint().equals(desired)) {
            // A newer canonical state supersedes an older unapplied operation. Record that
            // the old request was intentionally superseded; never replay stale state later.
            try {
                if (server != null && server.isSameThread()) {
                    UecsJournalSavedData journal = UecsJournalSavedData.get(server);
                    if (journal != null) {
                        record(journal, pending.operationId(), Stage.ROLLED_BACK, pending.operationKind(),
                                pending.actorId(), worldId(server), pending.dimension(), pending.stateVersion(),
                                server.getTickCount(), "superseded-by-newer-canonical-state");
                    }
                }
            } catch (Throwable finalizationFailure) {
                if (finalizationFailure instanceof VirtualMachineError error) throw error;
                if (finalizationFailure instanceof ThreadDeath death) throw death;
                lastFailure = "superseded-operation-finalization:" + describe(finalizationFailure);
            }
            PENDING_OPERATIONS.remove(key, pending);
            pending = null;
        }

        boolean retry = pending != null;
        UUID operationId = retry ? pending.operationId() : UUID.randomUUID();
        Result result = executeWithId(operationId, retry, server, actorId, dimension, operationKind,
                stateVersion, detail, receiverAccepts, apply, verifyApplied);
        if (result.stage() == Stage.PENDING_RETRY) {
            PENDING_OPERATIONS.put(key, new PendingOperation(operationId, desired, actorId,
                    clean(dimension, 128), clean(operationKind, 96), stateVersion));
        } else {
            PENDING_OPERATIONS.remove(key);
        }
        if (result.verified()) {
            VERIFIED_FINGERPRINTS.put(key, desired);
            settlePersistedSupersededOperations(server, actorId, operationKind, result.operationId());
        }
        return result;
    }

    /** After a current server-side state has been verified, close older persisted requests
     * for the same state channel. Their callbacks are not serializable across process restarts,
     * so the new verified canonical state supersedes rather than replays them. */
    private static void settlePersistedSupersededOperations(MinecraftServer server, UUID actorId,
                                                            String operationKind, UUID keepOperationId) {
        if (server == null || !server.isSameThread()) return;
        try {
            UecsJournalSavedData journal = UecsJournalSavedData.get(server);
            if (journal == null) return;
            String expectedActor = actorId == null ? "-" : actorId.toString();
            String expectedKind = clean(operationKind, 96);
            String currentWorld = worldId(server);
            for (String entry : journal.worldOperationEntries()) {
                String[] fields = entry.split("\\|", 10);
                if (fields.length < 8) continue;
                if (fields[0].equals(keepOperationId == null ? "" : keepOperationId.toString())) continue;
                if (!expectedActor.equals(fields[3])) continue;
                boolean sameChannel = expectedKind.equals(fields[2]);
                if (expectedKind.startsWith("BOSS_BAR_")) sameChannel = fields[2].startsWith("BOSS_BAR_");
                if (!sameChannel || !currentWorld.equals(fields[4])) continue;
                Stage previous;
                try { previous = Stage.valueOf(fields[1]); }
                catch (IllegalArgumentException malformed) { continue; }
                if (previous == Stage.VERIFIED || previous == Stage.REJECTED
                        || previous == Stage.FAILED || previous == Stage.ROLLED_BACK) continue;
                UUID oldId;
                try { oldId = UUID.fromString(fields[0]); }
                catch (IllegalArgumentException malformed) { continue; }
                long version;
                try { version = Long.parseLong(fields[6]); }
                catch (NumberFormatException malformed) { version = 0L; }
                record(journal, oldId, Stage.ROLLED_BACK, fields[2], actorId, currentWorld,
                        fields[5], version, server.getTickCount(), "superseded-by-current-verified-state");
            }
        } catch (Throwable failure) {
            if (failure instanceof VirtualMachineError error) throw error;
            if (failure instanceof ThreadDeath death) throw death;
            lastFailure = "persisted-pending-reconciliation:" + describe(failure);
        }
    }

    public static void resetForServerStop() {
        VERIFIED_FINGERPRINTS.clear();
        PENDING_OPERATIONS.clear();
        lastFailure = "";
    }

    public static String statusLine() {
        return "AliceWorldBridge: submitted=" + SUBMITTED.get() + ", verified=" + VERIFIED.get()
                + ", rejected=" + REJECTED.get() + ", failed=" + FAILED.get()
                + ", pendingRetry=" + PENDING.get() + ", lastFailure="
                + (lastFailure.isBlank() ? "none" : lastFailure);
    }

    public static boolean canTransition(Stage from, Stage to) {
        if (from == null || to == null || from == to) return false;
        return switch (from) {
            case EXECUTED -> to == Stage.COMMITTED || to == Stage.ROLLED_BACK || to == Stage.FAILED;
            case COMMITTED -> to == Stage.SUBMITTED || to == Stage.ROLLED_BACK || to == Stage.FAILED;
            case SUBMITTED -> to == Stage.ACCEPTED || to == Stage.REJECTED || to == Stage.ROLLED_BACK || to == Stage.FAILED;
            case ACCEPTED -> to == Stage.APPLIED || to == Stage.ROLLED_BACK || to == Stage.FAILED;
            case APPLIED -> to == Stage.VERIFIED || to == Stage.PENDING_RETRY || to == Stage.ROLLED_BACK || to == Stage.FAILED;
            case PENDING_RETRY -> to == Stage.SUBMITTED || to == Stage.VERIFIED || to == Stage.ROLLED_BACK || to == Stage.FAILED;
            case VERIFIED, REJECTED, FAILED, ROLLED_BACK -> false;
        };
    }

    private static boolean record(UecsJournalSavedData journal, UUID id, Stage stage, String kind,
                                  UUID actorId, String worldId, String dimension,
                                  long stateVersion, long tick, String detail) {
        String line = id + "|" + stage.name() + "|" + kind + "|" + (actorId == null ? "-" : actorId)
                + "|" + worldId + "|" + dimension + "|" + Math.max(0L, stateVersion)
                + "|" + Math.max(0L, tick) + "|" + clean(detail, 256);
        return journal.recordWorldOperation(id, line,
                stage == Stage.VERIFIED || stage == Stage.REJECTED || stage == Stage.FAILED || stage == Stage.ROLLED_BACK);
    }

    private static Result failWithoutJournal(UUID id, Stage stage, String detail) {
        lastFailure = clean(detail, 256);
        if (stage == Stage.FAILED) FAILED.incrementAndGet();
        else if (stage == Stage.REJECTED) REJECTED.incrementAndGet();
        else if (stage == Stage.PENDING_RETRY) PENDING.incrementAndGet();
        return new Result(id, stage, false, detail);
    }

    private static String worldId(MinecraftServer server) {
        try {
            Path root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(root.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (Throwable ignored) {
            return "unknown-world";
        }
    }

    private static String clean(String value, int max) {
        if (value == null || value.isBlank()) return "unknown";
        String result = value.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
        return result.length() > max ? result.substring(0, max) : result;
    }

    private static String describe(Throwable failure) {
        return failure.getClass().getSimpleName() + ":" + clean(String.valueOf(failure.getMessage()), 180);
    }
}
