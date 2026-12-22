package net.teramods.alicemod.sovereign;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.util.PrincessCombat;
import net.teramods.alicemod.uecs.UecsEntityIntegrity;
import net.teramods.alicemod.sovereign.SovereignAttackTransactionStateMachine.State;

import java.util.Map;
import java.util.IdentityHashMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentSkipListMap;

/**
 * Single AliceMOD-owned state machine for non-player terminal removal.
 *
 * LETHAL uses the normal hurt/death pipeline for vanilla and AliceMOD-owned entities;
 * other mods require an explicit public lifecycle adapter. DISCARD is limited to
 * vanilla/AliceMOD-owned entities and uses Entity.discard(). Both modes share the
 * exact-object verifier and bounded terminal-index retry queue.
 *
 * This service never edits third-party private registries or JAR management tables.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignErasureService {
    public static final float TERMINAL_DAMAGE = 1.0E12F;
    private static final int MAX_ACTION_RETRIES = 24;
    private static void requestDedicatedServerInPlaceRecovery(ServerLevel level) {
        if (level == null || level.getServer() == null) return;
        MinecraftServer server = level.getServer();
        // Integrated singleplayer uses the full same-save restart once the bounded
        // entity detach attempts are exhausted; do not keep mutating its old indexes.
        if (server.isSingleplayer() && !server.isDedicatedServer()) return;
        SovereignWorldInPlaceRecoveryService.request(level);
    }

    private static final int MAX_DETACH_RETRIES = 20;
    private static final int MAX_PENDING_TARGETS = 16_384;
    private static final long ACTION_RETRY_INTERVAL_TICKS = 5L;
    private static final long DETACH_RETRY_INTERVAL_TICKS = 20L;
    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();
    // Only due work is visited each tick; pending targets are not linearly scanned at 20 TPS.
    private static final ConcurrentSkipListMap<Long, ConcurrentLinkedQueue<Pending>> DUE_QUEUE =
            new ConcurrentSkipListMap<>();
    /** Exact-object, call-stack authorization so AliceMOD's own removal guards never block its finalizer. */
    private static final ThreadLocal<IdentityHashMap<Entity, Integer>> ACTIVE_REMOVAL_AUTHORIZATION =
            ThreadLocal.withInitial(IdentityHashMap::new);

    private enum Mode { LETHAL, DISCARD }
    private enum Phase { WAIT_DEATH, WAIT_ADAPTER, WAIT_INDEX_DETACH }
    private enum ActionOutcome { TERMINAL, WAIT_DEATH, WAIT_ADAPTER, REJECTED }

    private static final class Pending {
        private final int entityId;
        private final UUID uuid;
        private final UUID actorId;
        private final DamageSource source;
        private final Mode mode;
        private final ServerLevel ownerLevel;
        private final Entity exactTarget;
        private final UUID transactionId;
        private Phase phase;
        private int actionAttempts;
        private int detachAttempts;
        private boolean callbackReplayAttempted;
        private long nextAttemptAt;
        private volatile SovereignReentryPresentation completionPresentation;
        private volatile UUID completionOwnerId;

        private Pending(Entity target, UUID actorId, DamageSource source, Mode mode,
                        ServerLevel ownerLevel, Phase phase, long nextAttemptAt, UUID transactionId) {
            this.entityId = target.getId();
            this.uuid = target.getUUID();
            this.actorId = actorId;
            this.source = source;
            this.mode = mode;
            this.ownerLevel = ownerLevel;
            this.exactTarget = target;
            this.transactionId = transactionId;
            this.phase = phase;
            this.nextAttemptAt = nextAttemptAt;
            this.completionOwnerId = actorId;
        }
    }

    private static void schedulePending(Pending pending, long dueServerTick) {
        if (pending == null) return;
        pending.nextAttemptAt = dueServerTick;
        DUE_QUEUE.computeIfAbsent(dueServerTick, ignored -> new ConcurrentLinkedQueue<>()).add(pending);
    }

    private static void reschedulePending(Pending pending, MinecraftServer server, long delayTicks) {
        if (pending == null || server == null) return;
        schedulePending(pending, server.getTickCount() + Math.max(1L, delayTicks));
    }

    private SovereignErasureService() { }

    /** Compatibility entry for a Kin-owned projectile or melee hit. */
    public static boolean erase(LivingEntity target, Entity attacker) {
        if (attacker == null) return false;
        if (attacker instanceof net.teramods.alicemod.entity.ReconstructedKinEntity kin
                && kin.getPrincessUuid() != null) return erase(target, kin.getPrincessUuid());
        return erase(target, attacker.getUUID());
    }

    public static boolean erase(LivingEntity target, UUID actorId) {
        return eraseEntity(target, actorId);
    }

    public static boolean isPending(UUID targetId) {
        return targetId != null && PENDING.containsKey(targetId);
    }

    /**
     * True only while an owner-scoped target still needs its lethal/discard action.
     * Once the exact object has a terminal removal flag, remaining work is index detachment.
     * Integrated-world reconstruction is the recovery for those stale indexes, so they
     * must never hold the reconstruction barrier open.
     */
    public static boolean hasPendingForOwner(UUID ownerId) {
        if (ownerId == null) return false;
        for (Pending pending : PENDING.values()) {
            if (ownerId.equals(pending.actorId)
                    && pending.phase != Phase.WAIT_INDEX_DETACH
                    && !UecsEntityIntegrity.isTerminalRemovalFlagged(pending.exactTarget)) return true;
        }
        return false;
    }

    /** Attaches sword reconstruction to the exact pending instance, including one already removed but still indexed. */
    public static boolean markPendingForWorldReentry(Entity exactTarget,
            SovereignReentryPresentation presentation, UUID completionOwnerId) {
        if (exactTarget == null || presentation == null) return false;
        Pending pending = PENDING.get(exactTarget.getUUID());
        if (pending == null || pending.exactTarget != exactTarget) return false;
        if (pending.completionPresentation == null
                || presentation.priority() > pending.completionPresentation.priority()) {
            pending.completionPresentation = presentation;
            pending.completionOwnerId = completionOwnerId;
        } else if (presentation == pending.completionPresentation && pending.completionOwnerId == null) {
            pending.completionOwnerId = completionOwnerId;
        }
        AliceMOD.LOGGER.warn("[SOVEREIGN_ERASURE] reconstruction attached to exact pending target: uuid={} presentation={} completionOwner={} phase={}",
                pending.uuid, pending.completionPresentation, pending.completionOwnerId, pending.phase);
        if (pending.completionPresentation == SovereignReentryPresentation.PRINCESS
                && pending.ownerLevel != null) {
            // Princess reconstruction is scheduled when its erasure request joins an
            // already-running pending transaction, never after the target absence proof.
            SovereignWorldReentryService.requestPrincessCompletion(pending.ownerLevel,
                    pending.completionOwnerId == null ? pending.actorId : pending.completionOwnerId,
                    "princess-existing-erasure-joined", 2);
        }
        if (pending.phase == Phase.WAIT_INDEX_DETACH
                || UecsEntityIntegrity.isTerminalRemovalFlagged(pending.exactTarget)) {
            requestPendingReentry(pending, "terminal-index-rebuild-ready");
        }
        return true;
    }

    public static boolean isPending(Entity exactTarget) {
        if (exactTarget == null) return false;
        Pending pending = PENDING.get(exactTarget.getUUID());
        return pending != null && pending.exactTarget == exactTarget;
    }

    /** Exact-target permission consumed only by AliceMOD's own removal-boundary guards. */
    public static boolean isAuthorizedForRemoval(Entity exactTarget) {
        if (exactTarget == null) return false;
        IdentityHashMap<Entity, Integer> active = ACTIVE_REMOVAL_AUTHORIZATION.get();
        if (active.containsKey(exactTarget)) return true;
        return isPending(exactTarget) || SovereignPriorityController.isFinalizing(exactTarget);
    }

    /**
     * Authorizes removal of one exact Entity object for the duration of a synchronous
     * AliceMOD-owned finalization attempt. This is not a namespace/JAR-wide exemption.
     */
    public static RemovalAuthorization authorizeRemoval(Entity exactTarget) {
        if (exactTarget == null) throw new IllegalArgumentException("exactTarget is required");
        IdentityHashMap<Entity, Integer> active = ACTIVE_REMOVAL_AUTHORIZATION.get();
        active.put(exactTarget, active.getOrDefault(exactTarget, 0) + 1);
        return new RemovalAuthorization(exactTarget);
    }

    public static final class RemovalAuthorization implements AutoCloseable {
        private final Entity target;
        private boolean closed;
        private RemovalAuthorization(Entity target) { this.target = target; }
        @Override public void close() {
            if (closed) return;
            closed = true;
            IdentityHashMap<Entity, Integer> active = ACTIVE_REMOVAL_AUTHORIZATION.get();
            Integer depth = active.get(target);
            if (depth == null || depth <= 1) active.remove(target);
            else active.put(target, depth - 1);
            if (active.isEmpty()) ACTIVE_REMOVAL_AUTHORIZATION.remove();
        }
    }

    /** Main lethal attack path. Player targets retain the vanilla death/respawn lifecycle. */
    public static boolean eraseEntity(Entity target, UUID actorId) {
        return request(target, actorId, Mode.LETHAL, true, true);
    }

    /** No-drops/no-XP discard path for the Sovereign world-entity sweep. */
    public static boolean eraseLoadedEntity(Entity target, UUID actorId) {
        return request(target, actorId, Mode.DISCARD, false, false);
    }

    /** No-drops/no-XP discard path for a representation already marked as an exact alias. */
    public static boolean eraseLinkedRepresentation(Entity target, UUID actorId) {
        return request(target, actorId, Mode.DISCARD, false, false);
    }

    private static boolean request(Entity target, UUID actorId, Mode mode,
                                   boolean sealIdentity, boolean checkFriendly) {
        if (target == null || target.level().isClientSide || !(target.level() instanceof ServerLevel level)) return false;
        if (target instanceof Player) {
            if (mode == Mode.LETHAL && target instanceof ServerPlayer player) {
                PlayerDeathAttempt outcome = erasePlayerDeathOnly(player, actorId);
                return outcome == PlayerDeathAttempt.DEATH_STARTED || outcome == PlayerDeathAttempt.ALREADY_DYING;
            }
            return false;
        }
        if (NamelessAegisProtection.isDeathProtected(target)) return false;
        if (checkFriendly && actorId != null && PrincessCombat.isFriendlyActor(actorId, target)) return false;
        // Do not convert ordinary chunk unload/dimension-transfer state into a tombstone.
        if (target.isRemoved() && !UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_ERASURE] skipped non-terminal lifecycle state: uuid={} reason={}",
                    target.getUUID(), target.getRemovalReason());
            return false;
        }

        Pending existing = PENDING.get(target.getUUID());
        if (existing != null) return existing.exactTarget == target
                && UecsEntityIntegrity.confirmsTerminalRemoval(target, level);

        UUID transactionId = SovereignAttackTransactionService.begin(level, target,
                actorId == null ? null : level.getEntity(actorId), "erasure:" + mode.name().toLowerCase(java.util.Locale.ROOT));
        if (transactionId == null) return false;
        SovereignAttackTransactionService.transition(level, transactionId, State.VALIDATED,
                "server-side exact UUID/entity/dimension validated");
        SovereignAttackTransactionService.transition(level, transactionId, State.EXECUTING,
                "erasure request accepted by AliceMOD core");
        SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.ERASURE_PENDING,
                "sovereign-erasure-request", transactionId);

        Entity attacker = actorId == null ? null : level.getEntity(actorId);
        DamageSource source = SovereignDamageSystem.createSource(level, attacker);
        SovereignErasureContext context = new SovereignErasureContext(actorId, target.getUUID(),
                String.valueOf(target.getType()), level.getGameTime());

        boolean minecraftOrAliceTarget = isMinecraftOrAliceTarget(target);
        // Identity sealing is only an AliceMOD-owned feature. Never edit foreign target state.
        String identityToken = sealIdentity && isAliceOwnedTarget(target)
                ? SovereignAggressiveIsolation.prepareIdentity(target) : null;
        if (identityToken != null) SovereignAggressiveIsolation.sealAndPurge(level, target, identityToken);

        SovereignErasureAdapterRegistry.Outcome adapterOutcome = mode == Mode.LETHAL
                ? SovereignErasureAdapterRegistry.request(target, level, source, context)
                : SovereignErasureAdapterRegistry.Outcome.NOT_HANDLED;
        if (UecsEntityIntegrity.confirmsTerminalRemoval(target, level)) {
            completeImmediate(target, level, mode, context, transactionId);
            return true;
        }

        // An adapter that accepted the request owns completion. Do not issue a second
        // built-in kill/discard request against the same target.
        if (adapterOutcome == SovereignErasureAdapterRegistry.Outcome.REQUESTED) {
            if (PENDING.size() >= MAX_PENDING_TARGETS) {
                logPendingCap(target, mode);
                SovereignErasureAdapterRegistry.abandon(target);
                SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                        "pending-cap-reached-before-adapter-completion");
                SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.ALIVE,
                        "adapter-request-not-tracked", transactionId);
                return false;
            }
            Pending pending = new Pending(target, actorId, source, mode, level, Phase.WAIT_ADAPTER,
                    level.getServer().getTickCount() + ACTION_RETRY_INTERVAL_TICKS, transactionId);
            if (PENDING.putIfAbsent(target.getUUID(), pending) != null) {
                SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                        "duplicate-pending-target-entry");
                return false;
            }
            schedulePending(pending, pending.nextAttemptAt);
            SovereignAttackTransactionService.transition(level, transactionId, State.RECOVERY_PENDING,
                    "waiting-for-explicit-owner-adapter-to-complete");
            return false;
        }
        if (adapterOutcome == SovereignErasureAdapterRegistry.Outcome.REJECTED) {
            SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                    "owner-erasure-adapter-rejected-or-failed-closed");
            SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.ALIVE,
                    "owner-erasure-adapter-rejected", transactionId);
            return false;
        }

        // Foreign non-Living entities and generic DISCARD requests require an explicit
        // owner lifecycle adapter. A foreign LivingEntity may still receive the ordinary
        // Forge hurt/death pipeline; an owner damage adapter runs first only when it
        // explicitly supports this target, and its rejection is authoritative.
        if (!minecraftOrAliceTarget && (mode == Mode.DISCARD || !(target instanceof LivingEntity))) {
            SovereignErasureAdapterRegistry.abandon(target);
            SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                    "foreign-target-has-no-registered-public-erasure-adapter");
            SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.ALIVE,
                    "foreign-target-no-public-erasure-adapter", transactionId);
            return false;
        }

        // A previous normal kill/discard may already have set the irreversible removed flag.
        // Do not hit or run death callbacks again: only finish exact index detachment.
        if (UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
            SovereignErasureClientSync.broadcastRemoval(target, level, transactionId);
            if (PENDING.size() >= MAX_PENDING_TARGETS) {
                logPendingCap(target, mode);
                SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                        "terminal-removal-flagged-but-pending-cap-reached-no-retry-owner");
                return false;
            }
            Pending pending = new Pending(target, actorId, source, mode, level, Phase.WAIT_INDEX_DETACH,
                    level.getServer().getTickCount() + DETACH_RETRY_INTERVAL_TICKS, transactionId);
            if (PENDING.putIfAbsent(target.getUUID(), pending) != null) {
                SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                        "duplicate-pending-target-entry");
                return false;
            }
            schedulePending(pending, pending.nextAttemptAt);
            SovereignAttackTransactionService.transition(level, transactionId, State.RECOVERY_PENDING,
                    "terminal-removal-set-awaiting-exact-index-detach");
            try (RemovalAuthorization authorization = authorizeRemoval(target);
                 SovereignPriorityController.Scope finalState = SovereignPriorityController.enter(
                    target, SovereignPriorityController.Priority.SERVER_FINAL_STATE)) {
                SovereignUniversalAttackEngine.retryEntityIndexDetach(target, true);
                pending.callbackReplayAttempted = true;
            } catch (Throwable failure) {
                AliceMOD.LOGGER.debug("Initial terminal index-detach retry failed for {}: {}",
                        target.getUUID(), failure.toString());
            }
            if (UecsEntityIntegrity.confirmsTerminalRemoval(target, level)) {
                completePending(pending);
                return true;
            }
            requestDedicatedServerInPlaceRecovery(level);
            return false;
        }

        // Non-terminal remove flags are lifecycle transitions, not an invitation to override them.
        if (target.isRemoved()) {
            SovereignErasureAdapterRegistry.abandon(target.getUUID());
            SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                    "target-left-world-through-non-terminal-lifecycle");
            return false;
        }

        ActionOutcome actionOutcome = performAction(target, actorId, source, mode, transactionId);
        if (UecsEntityIntegrity.confirmsTerminalRemoval(target, level)) {
            completeImmediate(target, level, mode, context, transactionId);
            return true;
        }

        if (UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
            SovereignErasureClientSync.broadcastRemoval(target, level, transactionId);
            if (PENDING.size() >= MAX_PENDING_TARGETS) {
                logPendingCap(target, mode);
                SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                        "terminal-removal-set-but-detach-queue-full-no-retry-owner");
                SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.RECOVERY_PENDING,
                        "terminal-removal-set-but-detach-queue-full", transactionId);
                requestDedicatedServerInPlaceRecovery(level);
                return false;
            }
            Pending pending = new Pending(target, actorId, source, mode, level, Phase.WAIT_INDEX_DETACH,
                    level.getServer().getTickCount() + DETACH_RETRY_INTERVAL_TICKS, transactionId);
            if (PENDING.putIfAbsent(target.getUUID(), pending) == null) {
                schedulePending(pending, pending.nextAttemptAt);
                SovereignAttackTransactionService.transition(level, transactionId, State.RECOVERY_PENDING,
                        "terminal-removal-set-awaiting-index-detach");
                requestDedicatedServerInPlaceRecovery(level);
                return false;
            }
        }

        // A death animation or an opted-in owner adapter may complete asynchronously.
        // Keep one exact pending instance and never re-apply the damage request.
        if (actionOutcome == ActionOutcome.WAIT_DEATH || actionOutcome == ActionOutcome.WAIT_ADAPTER) {
            if (PENDING.size() >= MAX_PENDING_TARGETS) {
                logPendingCap(target, mode);
                SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                        "death-or-adapter-wait-queue-full");
                return false;
            }
            Phase phase = actionOutcome == ActionOutcome.WAIT_DEATH ? Phase.WAIT_DEATH : Phase.WAIT_ADAPTER;
            Pending pending = new Pending(target, actorId, source, mode, level, phase,
                    level.getServer().getTickCount() + ACTION_RETRY_INTERVAL_TICKS, transactionId);
            if (PENDING.putIfAbsent(target.getUUID(), pending) == null) {
                schedulePending(pending, pending.nextAttemptAt);
                SovereignAttackTransactionService.transition(level, transactionId, State.RECOVERY_PENDING,
                        phase == Phase.WAIT_DEATH ? "vanilla-death-animation-awaiting-terminal-removal"
                                : "owner-damage-adapter-awaiting-terminal-removal");
                return false;
            }
        }

        // Neither ordinary damage nor the optional adapter confirmed a death lifecycle.
        // Do not retry automatically: that could duplicate damage, drops or callbacks.
        SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                "normal-entity-pipeline-did-not-enter-a-verifiable-death-state");
        if (!target.isRemoved() && target instanceof LivingEntity living && living.isAlive()) {
            SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.ALIVE,
                    "terminal-action-rejected-or-did-not-kill", transactionId);
        }
        SovereignErasureAdapterRegistry.abandon(target);
        return false;
    }

    private static boolean isMinecraftOrAliceTarget(Entity target) {
        if (target == null) return false;
        var key = ForgeRegistries.ENTITY_TYPES.getKey(target.getType());
        if (key == null) return false;
        String className = target.getClass().getName();
        return ("minecraft".equals(key.getNamespace())
                    && className.startsWith("net.minecraft.world.entity."))
                || (AliceMOD.MODID.equals(key.getNamespace())
                    && className.startsWith("net.teramods.alicemod."));
    }

    private static boolean isAliceOwnedTarget(Entity target) {
        if (target == null) return false;
        var key = ForgeRegistries.ENTITY_TYPES.getKey(target.getType());
        return key != null && AliceMOD.MODID.equals(key.getNamespace())
                && target.getClass().getName().startsWith("net.teramods.alicemod.");
    }

    private static void completeImmediate(Entity target, ServerLevel level, Mode mode,
                                         SovereignErasureContext context, UUID transactionId) {
        SovereignEntityStateRegistry.mark(level, target,
                mode == Mode.DISCARD ? SovereignEntityStateRegistry.Status.ERASED : SovereignEntityStateRegistry.Status.DEAD,
                "terminal-removal-and-index-absence-verified", transactionId);
        SovereignErasureClientSync.broadcastRemoval(target, level, transactionId);
        SovereignErasureAdapterRegistry.confirmed(target, level, context);
        SovereignAttackTransactionService.transition(level, transactionId, State.COMMITTED,
                "terminal-removal-and-both-vanilla-indexes-verified");
        SovereignAttackTransactionService.transition(level, transactionId, State.VERIFIED,
                "exact-target-absence-confirmed");
    }

    private static ActionOutcome performAction(Entity target, UUID actorId, DamageSource source, Mode mode,
                                               UUID transactionId) {
        if (target == null || target instanceof Player || !(target.level() instanceof ServerLevel)) return ActionOutcome.REJECTED;
        if (mode == Mode.DISCARD && !isMinecraftOrAliceTarget(target)) return ActionOutcome.REJECTED;
        if (mode == Mode.LETHAL && !(target instanceof LivingEntity)
                && !isMinecraftOrAliceTarget(target)) return ActionOutcome.REJECTED;
        try (RemovalAuthorization authorization = authorizeRemoval(target);
             SovereignPriorityController.Scope attackScope = SovereignPriorityController.enter(
                    target, SovereignPriorityController.Priority.OWN_ABILITY_ATTACK);
             SovereignPriorityController.Scope finalState = SovereignPriorityController.enter(
                    target, SovereignPriorityController.Priority.SERVER_FINAL_STATE)) {
            if (mode == Mode.DISCARD) {
                target.discard();
                return UecsEntityIntegrity.isTerminalRemovalFlagged(target) ? ActionOutcome.TERMINAL : ActionOutcome.REJECTED;
            }
            if (source == null) return ActionOutcome.REJECTED;
            if (target instanceof LivingEntity living) {
                SovereignDamageSystem.TerminalDeathOutcome outcome =
                        SovereignDamageSystem.applyTerminalDeath(living, source, TERMINAL_DAMAGE, transactionId);
                if (UecsEntityIntegrity.isTerminalRemovalFlagged(target)) return ActionOutcome.TERMINAL;
                return switch (outcome) {
                    case VANILLA_DEATH_STARTED -> ActionOutcome.WAIT_DEATH;
                    case OWNER_ADAPTER_ACCEPTED -> ActionOutcome.WAIT_ADAPTER;
                    case REJECTED -> ActionOutcome.REJECTED;
                };
            }
            // Non-living vanilla/AliceMOD entities use the public vanilla discard lifecycle.
            target.discard();
            return UecsEntityIntegrity.isTerminalRemovalFlagged(target) ? ActionOutcome.TERMINAL : ActionOutcome.REJECTED;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_ERASURE] normal target lifecycle failed for {}: {}",
                    target.getUUID(), failure.getClass().getSimpleName());
            return ActionOutcome.REJECTED;
        }
    }

    private static PlayerDeathAttempt recordPlayerAttempt(UUID operationId, ServerPlayer player,
                                                           PlayerDeathAttempt outcome, String detail) {
        SovereignDamageSystem.DeliveryOutcome sharedOutcome = switch (outcome) {
            case DEATH_STARTED, ALREADY_DYING -> SovereignDamageSystem.DeliveryOutcome.APPLIED_VERIFIED;
            case PROTECTED_AEGIS, PROTECTED_RITUAL -> SovereignDamageSystem.DeliveryOutcome.PROTECTED;
            case INVALID_CONTEXT -> SovereignDamageSystem.DeliveryOutcome.INVALID_CONTEXT;
            case TRANSACTION_REJECTED -> SovereignDamageSystem.DeliveryOutcome.TRANSACTION_REJECTED;
            case DAMAGE_TYPE_UNAVAILABLE -> SovereignDamageSystem.DeliveryOutcome.INVALID_DAMAGE_PLAN;
            case HURT_REJECTED -> SovereignDamageSystem.DeliveryOutcome.HURT_REJECTED;
            case HURT_ACCEPTED_NO_DEATH -> SovereignDamageSystem.DeliveryOutcome.ACCEPTED_UNVERIFIED;
            case HURT_EXCEPTION -> SovereignDamageSystem.DeliveryOutcome.HURT_EXCEPTION;
        };
        SovereignDamageSystem.recordDeliveryOutcome(operationId, player, sharedOutcome, detail);
        return outcome;
    }

    public enum PlayerDeathAttempt {
        DEATH_STARTED, ALREADY_DYING, PROTECTED_AEGIS, PROTECTED_RITUAL, INVALID_CONTEXT,
        TRANSACTION_REJECTED, DAMAGE_TYPE_UNAVAILABLE, HURT_REJECTED, HURT_ACCEPTED_NO_DEATH, HURT_EXCEPTION
    }

    /** Players use the real server death/respawn lifecycle; they are never hard-removed. */
    public static PlayerDeathAttempt erasePlayerDeathOnly(ServerPlayer player, UUID actorId) {
        if (player == null || actorId == null || !(player.level() instanceof ServerLevel level)
                || player.serverLevel() != level || level.getServer() == null
                || !level.getServer().isSameThread()) return recordPlayerAttempt(null, player, PlayerDeathAttempt.INVALID_CONTEXT, "invalid-server-player-or-server-thread");
        if (!player.isAlive() || player.isDeadOrDying()) return recordPlayerAttempt(null, player, PlayerDeathAttempt.ALREADY_DYING, "target-already-in-death-lifecycle");
        // Aegis is preserved for ordinary damage, but the exact Princess-owned finalizer
        // may yield its death veto inside the target-scoped SERVER_FINAL_STATE scope below.
        if (NamelessRitualProtection.shouldProtect(player)) return recordPlayerAttempt(null, player, PlayerDeathAttempt.PROTECTED_RITUAL, "ritual-protection-active");

        UUID transactionId = SovereignAttackTransactionService.begin(level, player,
                level.getEntity(actorId), "player-death");
        if (transactionId == null) return recordPlayerAttempt(null, player, PlayerDeathAttempt.TRANSACTION_REJECTED, "attack-transaction-ledger-refused-player-erasure");
        SovereignAttackTransactionService.transition(level, transactionId, State.VALIDATED,
                "server-player-identity-and-protection-policy-validated");
        SovereignAttackTransactionService.transition(level, transactionId, State.EXECUTING,
                "player-terminal-damage-through-normal-hurt-death-events");

        final DamageSource source;
        try {
            source = SovereignDamageSystem.createPlayerTerminationSource(level, level.getEntity(actorId));
        } catch (Throwable unavailableDamageType) {
            SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                    "player-termination-damage-type-unavailable-" + unavailableDamageType.getClass().getSimpleName());
            return recordPlayerAttempt(transactionId, player, PlayerDeathAttempt.DAMAGE_TYPE_UNAVAILABLE, "player-termination-damage-type-unavailable");
        }

        float healthBefore = player.getHealth();
        boolean hurtAccepted;
        try (SovereignPriorityController.Scope attackScope = SovereignPriorityController.enter(
                    player, SovereignPriorityController.Priority.OWN_ABILITY_ATTACK, TERMINAL_DAMAGE);
             SovereignPriorityController.Scope finalState = SovereignPriorityController.enter(
                    player, SovereignPriorityController.Priority.SERVER_FINAL_STATE)) {
            // Recheck immediately before applying, so an Aegis/Ritual protection activated
            // during the sequence still prevents the terminal action.
            if (NamelessAegisProtection.isDeathProtected(player)) {
                SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                        "player-became-aegis-protected-before-terminal-hit");
                return recordPlayerAttempt(transactionId, player, PlayerDeathAttempt.PROTECTED_AEGIS, "aegis-protection-active");
            }
            if (NamelessRitualProtection.shouldProtect(player)) {
                SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                        "player-became-ritual-protected-before-terminal-hit");
                return recordPlayerAttempt(transactionId, player, PlayerDeathAttempt.PROTECTED_RITUAL, "ritual-protection-active");
            }
            hurtAccepted = player.hurt(source, SovereignDynamicDamageCompiler.apply(TERMINAL_DAMAGE, 1.0F, 0.0F));
        } catch (Throwable failure) {
            SovereignAttackTransactionService.transition(level, transactionId, State.FAILED,
                    "player-hurt-exception-" + failure.getClass().getSimpleName());
            return recordPlayerAttempt(transactionId, player, PlayerDeathAttempt.HURT_EXCEPTION, "player-hurt-threw");
        }

        boolean deathObserved = !player.isAlive() || player.isDeadOrDying();
        if (deathObserved) {
            SovereignEntityStateRegistry.mark(level, player, SovereignEntityStateRegistry.Status.DEATH_PENDING,
                    "sovereign-player-terminal-damage-result", transactionId);
            SovereignAttackTransactionService.transition(level, transactionId, State.COMMITTED,
                    "player-death-state-observed-after-terminal-damage");
            SovereignAttackTransactionService.transition(level, transactionId, State.VERIFIED,
                    "normal-player-death-and-respawn-lifecycle-retained");
            AliceMOD.LOGGER.debug("[PRINCESS_PLAYER_ERASURE] terminal death started: uuid={} attack={} hurtAccepted={} healthBefore={} healthAfter={} creative={}",
                    player.getUUID(), transactionId, hurtAccepted, healthBefore, player.getHealth(), player.isCreative());
            return recordPlayerAttempt(transactionId, player, PlayerDeathAttempt.DEATH_STARTED, "server-player-death-state-observed");
        }

        String rejection = hurtAccepted ? "player-hurt-accepted-but-no-death-state" : "player-hurt-returned-false";
        SovereignAttackTransactionService.transition(level, transactionId, State.FAILED, rejection);
        AliceMOD.LOGGER.debug("[PRINCESS_PLAYER_ERASURE] terminal damage did not enter death state: uuid={} attack={} result={} healthBefore={} healthAfter={} creative={} invulnerable={} invulnerableTime={}",
                player.getUUID(), transactionId, rejection, healthBefore, player.getHealth(),
                player.isCreative(), player.isInvulnerable(), player.invulnerableTime);
        return recordPlayerAttempt(transactionId, player,
                hurtAccepted ? PlayerDeathAttempt.HURT_ACCEPTED_NO_DEATH : PlayerDeathAttempt.HURT_REJECTED,
                rejection);
    }

    /** Strict success requires terminal removal plus absence from both vanilla lookup indexes. */
    public static boolean confirmedTerminalAbsence(Entity target, ServerLevel level) {
        return UecsEntityIntegrity.confirmsTerminalRemoval(target, level);
    }

    /**
     * Runs a bounded in-place recovery pulse for exact terminal-removal targets in one
     * dimension. This replaces the former player logout/dimension-hop/world-reopen path.
     * It never mutates arbitrary manager collections: it replays the exact vanilla
     * EntityInLevelCallback under AliceMOD's existing removal authorization and then
     * verifies both vanilla lookup indexes before reporting success.
     *
     * @return number of eligible pending targets examined
     */
    public static int reconcilePendingInLevel(ServerLevel level, int limit) {
        if (level == null || limit <= 0 || level.getServer() == null
                || !level.getServer().isSameThread()) return 0;

        int examined = 0;
        for (Pending pending : PENDING.values()) {
            if (examined >= limit) break;
            if (pending == null || pending.ownerLevel != level
                    || pending.phase != Phase.WAIT_INDEX_DETACH) continue;

            Entity target = pending.exactTarget;
            if (target == null || target.level() != level
                    || !UecsEntityIntegrity.isTerminalRemovalFlagged(target)) continue;

            examined++;
            if (UecsEntityIntegrity.confirmsTerminalRemoval(target, level)) {
                completePending(pending);
                continue;
            }

            try (RemovalAuthorization authorization = authorizeRemoval(target);
                 SovereignPriorityController.Scope finalState = SovereignPriorityController.enter(
                         target, SovereignPriorityController.Priority.SERVER_FINAL_STATE)) {
                // Re-read the exact instance immediately before callback replay. If its
                // UUID has been rebound, never apply the old removal to the replacement.
                Entity uuidOwner = level.getEntity(target.getUUID());
                Entity idOwner = level.getEntity(target.getId());
                if ((uuidOwner == null || uuidOwner == target) && (idOwner == null || idOwner == target)) {
                    SovereignUniversalAttackEngine.retryEntityIndexDetach(target, true);
                }
            } catch (Throwable failure) {
                AliceMOD.LOGGER.debug("[SOVEREIGN_IN_PLACE_RECOVERY] exact detach replay failed for {}: {}",
                        pending.uuid, failure.toString());
            }

            if (UecsEntityIntegrity.confirmsTerminalRemoval(target, level)) {
                completePending(pending);
            } else {
                // The client packet is idempotent and guards against a reused server ID.
                // Re-send only for this exact terminal object; no client world reload occurs.
                SovereignErasureClientSync.broadcastRemoval(target, level, pending.transactionId);
                pending.callbackReplayAttempted = true;
                reschedulePending(pending, level.getServer(), DETACH_RETRY_INTERVAL_TICKS);
            }
        }
        return examined;
    }

    /** Called once per server tick from the authority loop; examines only due queue entries. */
    public static void tickRetries(MinecraftServer server) {
        if (server == null || !server.isSameThread() || DUE_QUEUE.isEmpty()) return;
        long now = server.getTickCount();
        while (true) {
            Map.Entry<Long, ConcurrentLinkedQueue<Pending>> due = DUE_QUEUE.firstEntry();
            if (due == null || due.getKey() > now) return;
            if (!DUE_QUEUE.remove(due.getKey(), due.getValue())) continue;
            Pending pending;
            while ((pending = due.getValue().poll()) != null) {
                if (pending.nextAttemptAt != due.getKey()
                        || PENDING.get(pending.uuid) != pending) continue; // stale schedule node
                processDuePending(server, pending, now);
            }
        }
    }

    private static void processDuePending(MinecraftServer server, Pending pending, long now) {
        ServerLevel level = pending.ownerLevel;
        Entity target = pending.exactTarget;
        if (level == null || level.getServer() != server || target == null) {
            PENDING.remove(pending.uuid, pending);
            abandonPending(pending);
            return;
        }
        if (UecsEntityIntegrity.confirmsTerminalRemoval(target, level)) {
            completePending(pending);
            return;
        }
        if (target.level() != level || NamelessAegisProtection.isDeathProtected(target)
                || (target.isRemoved() && !UecsEntityIntegrity.isTerminalRemovalFlagged(target))) {
            PENDING.remove(pending.uuid, pending);
            abandonPending(pending);
            return;
        }
        if (pending.phase == Phase.WAIT_DEATH || pending.phase == Phase.WAIT_ADAPTER) {
            if (UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
                pending.phase = Phase.WAIT_INDEX_DETACH;
                reschedulePending(pending, server, DETACH_RETRY_INTERVAL_TICKS);
                return;
            }
            if (target instanceof LivingEntity living && (living.isDeadOrDying() || !living.isAlive())) {
                // The vanilla death animation removes the exact entity after its normal
                // death ticks. Waiting is safe; repeating hurt() would duplicate events.
                pending.phase = Phase.WAIT_DEATH;
                pending.actionAttempts++;
                if (pending.actionAttempts >= MAX_ACTION_RETRIES) {
                    PENDING.remove(pending.uuid, pending);
                    abandonPending(pending);
                } else {
                    reschedulePending(pending, server, ACTION_RETRY_INTERVAL_TICKS);
                }
                return;
            }
            if (pending.phase == Phase.WAIT_DEATH) {
                PENDING.remove(pending.uuid, pending);
                if (target instanceof LivingEntity living && living.isAlive()) {
                    SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.ALIVE,
                            "death-event-cancelled-or-target-revived-before-removal", pending.transactionId);
                }
                abandonPending(pending);
                return;
            }
            pending.actionAttempts++;
            if (pending.actionAttempts >= MAX_ACTION_RETRIES) {
                PENDING.remove(pending.uuid, pending);
                if (target instanceof LivingEntity living && living.isAlive()) {
                    SovereignEntityStateRegistry.mark(level, target, SovereignEntityStateRegistry.Status.ALIVE,
                            "owner-adapter-did-not-complete-terminal-removal", pending.transactionId);
                }
                abandonPending(pending);
            } else {
                reschedulePending(pending, server, ACTION_RETRY_INTERVAL_TICKS);
            }
            return;
        }
        if (pending.phase == Phase.WAIT_INDEX_DETACH && !UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
            PENDING.remove(pending.uuid, pending);
            abandonPending(pending);
            return;
        }
        if (pending.phase == Phase.WAIT_INDEX_DETACH || UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
            pending.phase = Phase.WAIT_INDEX_DETACH;
            try (RemovalAuthorization authorization = authorizeRemoval(target);
                 SovereignPriorityController.Scope finalState = SovereignPriorityController.enter(
                    target, SovereignPriorityController.Priority.SERVER_FINAL_STATE)) {
                SovereignUniversalAttackEngine.retryEntityIndexDetach(target, !pending.callbackReplayAttempted);
                pending.callbackReplayAttempted = true;
            } catch (Throwable failure) {
                AliceMOD.LOGGER.debug("[SOVEREIGN_ERASURE] index-detach retry failed for {}: {}",
                        pending.uuid, failure.toString());
            }

            if (UecsEntityIntegrity.confirmsTerminalRemoval(target, level)) {
                completePending(pending);
                return;
            }
            if (UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
                requestDedicatedServerInPlaceRecovery(level);
            }
            if (pending.detachAttempts < 3) {
                SovereignErasureClientSync.broadcastRemoval(target, level, pending.transactionId);
            }
            pending.detachAttempts++;
            if (pending.detachAttempts >= MAX_DETACH_RETRIES) {
                PENDING.remove(pending.uuid, pending);
                abandonPending(pending);
                AliceMOD.LOGGER.error("[SOVEREIGN_ERASURE] terminal object remains in vanilla entity indexes after detach grace period: uuid={} type={} class={} id={} mode={} attempts={} state={}",
                        pending.uuid, target.getType(), target.getClass().getName(), pending.entityId,
                        pending.mode, pending.detachAttempts, UecsEntityIntegrity.snapshot(target, level));
                if (!(target instanceof Player) && !SovereignWorldEntityErasureService.ownsTarget(server, target)) {
                    boolean princessOwned = pending.actorId != null
                            && NamelessPrincessAuthority.isPresent(level, pending.actorId);
                    if (princessOwned) {
                        SovereignWorldReentryService.requestPrincessCompletion(level,
                                pending.actorId, "princess-target-index-detach-exhausted", 2);
                    } else {
                        SovereignWorldReentryService.request(level, SovereignReentryPresentation.GENERIC,
                                pending.actorId, "terminal-index-detach-exhausted");
                    }
                }
            } else {
                reschedulePending(pending, server, DETACH_RETRY_INTERVAL_TICKS);
            }
        }
    }

    private static void completePending(Pending pending) {
        PENDING.remove(pending.uuid, pending);
        SovereignEntityStateRegistry.mark(pending.ownerLevel, pending.exactTarget,
                pending.mode == Mode.DISCARD ? SovereignEntityStateRegistry.Status.ERASED : SovereignEntityStateRegistry.Status.DEAD,
                "pending-terminal-absence-verified", pending.transactionId);
        SovereignErasureClientSync.broadcastRemoval(pending.exactTarget, pending.ownerLevel, pending.transactionId);
        SovereignErasureAdapterRegistry.confirmed(pending.exactTarget, pending.ownerLevel,
                new SovereignErasureContext(pending.actorId, pending.uuid,
                        String.valueOf(pending.exactTarget.getType()), pending.ownerLevel.getGameTime()));
        State state = SovereignAttackTransactionService.state(pending.transactionId);
        if (state == State.RECOVERY_PENDING) {
            SovereignAttackTransactionService.transition(pending.ownerLevel, pending.transactionId,
                    State.RECOVERED, "bounded-exact-index-detach-recovery-succeeded");
        } else if (state == State.EXECUTING) {
            SovereignAttackTransactionService.transition(pending.ownerLevel, pending.transactionId,
                    State.COMMITTED, "terminal-absence-recovered-before-transaction-commit");
        }
        SovereignAttackTransactionService.transition(pending.ownerLevel, pending.transactionId,
                State.VERIFIED, "exact-target-absence-confirmed-after-retry");
        AliceMOD.LOGGER.debug("[SOVEREIGN_ERASURE] confirmed terminal absence: uuid={} mode={}",
                pending.uuid, pending.mode);
        requestPendingReentry(pending, "pending-target-confirmed");
    }

    private static void abandonPending(Pending pending) {
        if (pending == null) return;
        SovereignErasureAdapterRegistry.abandon(pending.uuid);
        State state = SovereignAttackTransactionService.state(pending.transactionId);
        if (state == State.RECOVERY_PENDING || state == State.EXECUTING || state == State.COMMITTED) {
            SovereignAttackTransactionService.transition(pending.ownerLevel, pending.transactionId,
                    State.FAILED, "bounded-retry-ended-without-terminal-absence");
        }
        requestPendingReentry(pending, "pending-target-retry-exhausted");
    }

    private static void requestPendingReentry(Pending pending, String outcome) {
        if (pending == null
                || (pending.exactTarget instanceof Player
                    && pending.completionPresentation != SovereignReentryPresentation.PRINCESS)
                || pending.completionPresentation == null || pending.ownerLevel == null
                || pending.ownerLevel.getServer() == null) return;
        String origin = pending.completionPresentation == SovereignReentryPresentation.PRINCESS
                ? "princess-" : "sovereign-blade-";
        UUID completionOwner = pending.completionOwnerId == null ? pending.actorId : pending.completionOwnerId;
        if (pending.completionPresentation == SovereignReentryPresentation.PRINCESS) {
            SovereignWorldReentryService.requestPrincessCompletion(pending.ownerLevel,
                    completionOwner, origin + outcome, 2);
        } else {
            SovereignWorldReentryService.request(pending.ownerLevel, pending.completionPresentation,
                    completionOwner, origin + outcome);
        }
    }

    private static void logPendingCap(Entity target, Mode mode) {
        AliceMOD.LOGGER.error("[SOVEREIGN_ERASURE] pending queue cap reached; target remains tombstoned but untracked: uuid={} mode={} cap={}",
                target.getUUID(), mode, MAX_PENDING_TARGETS);
    }


    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (event == null || event.getServer() == null) return;
        MinecraftServer stopped = event.getServer();
        PENDING.entrySet().removeIf(entry -> entry.getValue().ownerLevel.getServer() == stopped);
        DUE_QUEUE.clear();
    }
}
