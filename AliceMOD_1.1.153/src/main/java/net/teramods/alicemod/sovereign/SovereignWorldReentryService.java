package net.teramods.alicemod.sovereign;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.mixin.SovereignMinecraftServerStorageAccessor;
import net.teramods.alicemod.util.AliceTransformationService;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Rebuilds the entire local integrated world by using the vanilla save/stop/re-open path.
 * The client is kept on an AliceMOD maintenance screen; it never navigates to the title screen.
 * Remote dedicated servers cannot be restarted by a client, so they retain the bounded
 * connected-player refresh fallback.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignWorldReentryService {
    private static final long DIMENSION_COOLDOWN_TICKS = 40L;
    private static final long PLAYER_COOLDOWN_TICKS = 100L;
    private static final long RETRY_DELAY_TICKS = 20L;
    private static final int MAX_PLAYERS_PER_TICK = 1;
    private static final int MAX_REENTRY_ATTEMPTS = 2;
    // Bound the wait for stale manager indexes; Princess work is grouped into one batch below.
    private static final long MAX_BLADE_BARRIER_TICKS = 240L;
    /** Fallback handoff window for Princess operations whose presentation has no longer sequence. */
    private static final int PRINCESS_REENTRY_FIXED_DELAY_TICKS = 60;
    private static final int PRINCESS_REENTRY_MIN_HANDOFF_TICKS = 2;
    private static final int PRINCESS_REENTRY_MAX_DELAY_TICKS = 200;
    /** Packet transport acceptance is not a server-stop acknowledgement. Retry only a few times. */
    private static final int REENTRY_COMMIT_RETRY_DELAY_TICKS = 40;
    private static final int MAX_REENTRY_COMMIT_DISPATCH_ATTEMPTS = 3;

    private static final ArrayDeque<PlayerRefreshRequest> QUEUE = new ArrayDeque<>();
    private static final Set<UUID> QUEUED_PLAYERS = new HashSet<>();
    private static final Map<UUID, Long> LAST_PLAYER_REFRESH = new HashMap<>();
    private static final Map<ResourceKey<Level>, Long> LAST_DIMENSION_REQUEST = new HashMap<>();
    private static boolean integratedHardReentryRequested;
    // The mixin-owned tick and Forge fallback can both reach this service. A single
    // server tick must advance the barrier only once, especially around prepare/commit.
    private static MinecraftServer lastProcessedServer;
    private static int lastProcessedServerTick = Integer.MIN_VALUE;
    private static PendingIntegratedReentry pendingIntegratedReentry;
    // One-shot, server-identity-scoped token. It is armed only after the host accepted the
    // same-save rebuild packet, then becomes active for the actual MinecraftServer.stopServer
    // save/close window. It never affects ordinary saves or other server instances.
    private static volatile MinecraftServer entitySaveSuppressionArmedServer;
    private static volatile MinecraftServer entitySaveSuppressionActiveServer;
    private static volatile String entitySaveSuppressionSaveId = "";
    private static volatile long entitySaveSuppressionArmExpiresAt = Long.MIN_VALUE;
    private static final long ENTITY_SAVE_SUPPRESSION_ARM_TTL_TICKS = 200L;
    // Retained across the integrated-server stop/re-open boundary. It prevents one long
    // Princess volley from scheduling a fresh whole-world rebuild after every reconnect.
    private static PrincessBatchLatch princessBatchLatch;
    private static final int PRINCESS_BATCH_RELEASE_QUIET_TICKS = 100;
    private static final int PRINCESS_BATCH_MAX_RETAIN_TICKS = 600;

    private static final class PrincessBatchLatch {
        private final String saveId;
        private final UUID ownerId;
        private boolean rebuildCommitted;
        private int quietTicks;
        private int retainedTicks;

        private PrincessBatchLatch(String saveId, UUID ownerId) {
            this.saveId = saveId;
            this.ownerId = ownerId;
        }
    }

    private static final class PendingIntegratedReentry {
        private final String saveId;
        private SovereignReentryPresentation presentation;
        private UUID ownerId;
        private String reason;
        private long requestedTick;
        private int princessDelayTicks;
        private int quietTicks;
        private boolean prepareSent;
        private int preparedPresentationId = -1;
        private long lastBarrierLogTick = Long.MIN_VALUE;
        private long lastCommitDispatchTick = Long.MIN_VALUE;
        private int commitDispatchAttempts;
        private boolean commitDispatchOutstanding;

        private PendingIntegratedReentry(String saveId, SovereignReentryPresentation presentation,
                                         UUID ownerId, String reason, long requestedTick,
                                         int princessDelayTicks) {
            this.saveId = saveId;
            this.presentation = presentation;
            this.ownerId = ownerId;
            this.reason = reason;
            this.requestedTick = requestedTick;
            this.princessDelayTicks = princessDelayTicks;
        }
    }

    private SovereignWorldReentryService() { }

    /** Arms entity-only save suppression for the exact integrated server/save being rebuilt. */
    private static void armEntitySaveSuppression(MinecraftServer server, String saveId) {
        if (!isIntegratedHost(server) || !server.isSameThread() || !isUsableSaveId(saveId)
                || !saveId.equals(readSaveId(server))) return;
        entitySaveSuppressionSaveId = saveId;
        entitySaveSuppressionArmExpiresAt = server.getTickCount() + ENTITY_SAVE_SUPPRESSION_ARM_TTL_TICKS;
        entitySaveSuppressionArmedServer = server;
        entitySaveSuppressionActiveServer = null;
        AliceMOD.LOGGER.warn("[SOVEREIGN_ENTITY_SAVE] armed for same-save reconstruction: save={} expiresAtTick={} scope=entity-payloads-only",
                saveId, entitySaveSuppressionArmExpiresAt);
    }

    /** Called at MinecraftServer.stopServer HEAD; normal/manual shutdowns have no matching token. */
    public static void beginEntitySaveSuppressionForStop(MinecraftServer server) {
        if (server == null || entitySaveSuppressionArmedServer != server || !isIntegratedHost(server)) return;
        if (server.getTickCount() > entitySaveSuppressionArmExpiresAt
                || !entitySaveSuppressionSaveId.equals(readSaveId(server))) {
            clearEntitySaveSuppression(server);
            AliceMOD.LOGGER.warn("[SOVEREIGN_ENTITY_SAVE] stale or mismatched re-entry token discarded; vanilla entity saving remains enabled");
            return;
        }
        entitySaveSuppressionActiveServer = server;
        AliceMOD.LOGGER.warn("[SOVEREIGN_ENTITY_SAVE] active for integrated-server stop: save={} entity storage payloads will be empty; playerdata/chunks/block entities remain on vanilla save path",
                entitySaveSuppressionSaveId);
    }

    /** Called at MinecraftServer.stopServer RETURN and ServerStoppedEvent. */
    public static void endEntitySaveSuppressionForStop(MinecraftServer server) {
        if (server != null && (entitySaveSuppressionArmedServer == server
                || entitySaveSuppressionActiveServer == server)) {
            clearEntitySaveSuppression(server);
        }
    }

    /** Used only by the EntityStorage save-boundary mixin. */
    public static boolean shouldReplaceEntitySavePayload(ServerLevel level) {
        MinecraftServer active = entitySaveSuppressionActiveServer;
        return level != null && active != null && level.getServer() == active;
    }

    private static void clearEntitySaveSuppression(MinecraftServer server) {
        if (entitySaveSuppressionArmedServer == server) entitySaveSuppressionArmedServer = null;
        if (entitySaveSuppressionActiveServer == server) entitySaveSuppressionActiveServer = null;
        if (entitySaveSuppressionArmedServer == null && entitySaveSuppressionActiveServer == null) {
            entitySaveSuppressionSaveId = "";
            entitySaveSuppressionArmExpiresAt = Long.MIN_VALUE;
        }
    }

    private record PlayerRefreshRequest(UUID playerId, ResourceKey<Level> dimension,
                                        long dueTick, String reason, int attempts) { }

    /**
     * On singleplayer, requests a complete save/stop/re-open of the active integrated world.
     * On a remote server, queues a bounded connected-player refresh because this client
     * cannot restart a server process it does not own.
     */
    public static void request(ServerLevel affectedLevel) {
        request(affectedLevel, SovereignReentryPresentation.GENERIC, null, "world-entity-index-recovery");
    }

    /** Requests a rebuild with an origin-specific screen and optional owner completion barrier. */
    public static void request(ServerLevel affectedLevel, SovereignReentryPresentation presentation,
                               UUID ownerId, String reason) {
        request(affectedLevel, presentation, ownerId, reason, PRINCESS_REENTRY_FIXED_DELAY_TICKS);
    }

    /** Requests re-entry with a fixed operation-duration handoff, never a target-removal confirmation. */
    public static void request(ServerLevel affectedLevel, SovereignReentryPresentation presentation,
                               UUID ownerId, String reason, int princessDelayTicks) {
        requestInternal(affectedLevel, presentation, ownerId, reason, princessDelayTicks, true);
    }

    /**
     * Records a completion/confirmation callback without extending an already-started
     * Princess handoff. Removal proofs are diagnostic only and must never move the
     * reconstruction deadline farther into the future.
     */
    public static void requestPrincessCompletion(ServerLevel affectedLevel, UUID ownerId,
                                                 String reason, int minimumDelayTicks) {
        if (affectedLevel == null || affectedLevel.isClientSide || affectedLevel.getServer() == null) return;
        MinecraftServer server = affectedLevel.getServer();
        if (!server.isSameThread()) return;
        if (isIntegratedHost(server) && pendingIntegratedReentry != null
                && pendingIntegratedReentry.presentation == SovereignReentryPresentation.PRINCESS) {
            try {
                String saveId = readSaveId(server);
                if (pendingIntegratedReentry.saveId.equals(saveId)) {
                    // The prepare screen and bounded deadline are already armed. In particular,
                    // do not extend them because a UUID/entity-manager removal check completed late.
                    return;
                }
            } catch (Throwable failure) {
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] could not compare save identity during completion callback: {}",
                        failure.toString());
            }
        }
        requestInternal(affectedLevel, SovereignReentryPresentation.PRINCESS, ownerId,
                reason, minimumDelayTicks, false);
    }

    private static void requestInternal(ServerLevel affectedLevel, SovereignReentryPresentation presentation,
                                        UUID ownerId, String reason, int princessDelayTicks,
                                        boolean extendPrincessBatch) {
        if (affectedLevel == null || affectedLevel.isClientSide || affectedLevel.getServer() == null) return;
        MinecraftServer server = affectedLevel.getServer();
        if (!server.isSameThread()) return;
        SovereignReentryPresentation selectedPresentation = presentation == null
                ? SovereignReentryPresentation.GENERIC : presentation;
        String selectedReason = reason == null || reason.isBlank() ? "unspecified" : reason;

        if (isIntegratedHost(server)) {
            // Integrated singleplayer must rebuild the entire world graph. Do not queue
            // in-place retries against the stale ServerLevel that is about to stop.
            requestIntegratedWorldRebuild(server, affectedLevel, selectedPresentation, ownerId,
                    selectedReason, princessDelayTicks, extendPrincessBatch);
            return;
        }
        SovereignWorldInPlaceRecoveryService.request(affectedLevel);
        long now = server.getTickCount();
        ResourceKey<Level> dimension = affectedLevel.dimension();
        long previous = LAST_DIMENSION_REQUEST.getOrDefault(dimension, Long.MIN_VALUE / 2);
        if (now - previous < DIMENSION_COOLDOWN_TICKS) return;

        int queued = 0;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            if (player == null || player.serverLevel() != affectedLevel || player.connection == null) continue;
            if (requestPlayer(server, player, selectedReason)) queued++;
        }
        if (queued > 0) {
            LAST_DIMENSION_REQUEST.put(dimension, now);
            AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] queued vanilla player refresh: dimension={} players={} tick={} mode=connected-respawn-replacement",
                    dimension.location(), queued, now);
        } else {
            AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] no connected player eligible for refresh: dimension={} tick={}",
                    dimension.location(), now);
        }
    }


    /** Queues a refresh for one already-connected player whose vanilla index is inconsistent. */
    public static boolean requestPlayer(MinecraftServer server, ServerPlayer player, String reason) {
        if (server == null || player == null || !server.isSameThread()
                || player.getServer() != server
                || server.getPlayerList().getPlayer(player.getUUID()) != player
                || player.connection == null || !player.connection.isAcceptingMessages()) return false;
        if (isIntegratedHost(server)) {
            return requestIntegratedWorldRebuild(server, player.serverLevel(),
                    SovereignReentryPresentation.GENERIC, null,
                    reason == null ? "connected-player-index-mismatch" : reason,
                    PRINCESS_REENTRY_MIN_HANDOFF_TICKS, true);
        }

        UUID id = player.getUUID();
        long now = server.getTickCount();
        if (QUEUED_PLAYERS.contains(id)) return false;
        long last = LAST_PLAYER_REFRESH.getOrDefault(id, Long.MIN_VALUE / 2);
        if (now - last < PLAYER_COOLDOWN_TICKS) return false;

        QUEUED_PLAYERS.add(id);
        QUEUE.addLast(new PlayerRefreshRequest(id, player.serverLevel().dimension(), now + 1L,
                reason == null || reason.isBlank() ? "unspecified" : reason, 0));
        AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] queued player lifecycle refresh: player={} dimension={} reason={} dueTick={}",
                id, player.serverLevel().dimension().location(), reason, now + 1L);
        return true;
    }

    /** Called by the existing authoritative server tick. */
    public static void tick(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return;
        if (entitySaveSuppressionArmedServer == server
                && entitySaveSuppressionActiveServer != server
                && server.getTickCount() > entitySaveSuppressionArmExpiresAt) {
            clearEntitySaveSuppression(server);
            AliceMOD.LOGGER.warn("[SOVEREIGN_ENTITY_SAVE] unused re-entry token expired; ordinary entity saving remains enabled");
        }
        int currentTick = server.getTickCount();
        if (lastProcessedServer == server && lastProcessedServerTick == currentTick) return;
        lastProcessedServer = server;
        lastProcessedServerTick = currentTick;
        // Integrated singleplayer is handled only by a same-save server/world rebuild.
        // Never run old in-place repair pulses against the graph being replaced.
        if (isIntegratedHost(server)) {
            tickIntegratedWorldReentry(server);
            return;
        }
        SovereignWorldInPlaceRecoveryService.tick(server);
        if (QUEUE.isEmpty()) return;

        long now = server.getTickCount();
        int refreshed = 0;
        int inspected = 0;
        int inspectLimit = QUEUE.size();
        while (refreshed < MAX_PLAYERS_PER_TICK && inspected < inspectLimit && !QUEUE.isEmpty()) {
            PlayerRefreshRequest request = QUEUE.removeFirst();
            inspected++;
            if (request.dueTick() > now) {
                QUEUE.addLast(request);
                continue;
            }

            UUID id = request.playerId();
            QUEUED_PLAYERS.remove(id);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null || player.connection == null || !player.connection.isAcceptingMessages()
                    || !player.serverLevel().dimension().equals(request.dimension())) {
                AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] skipped stale/offline request: player={} reason={}", id, request.reason());
                continue;
            }
            // Avoid tearing a player out of a live vehicle/passenger relationship. It can
            // be retried on a later tick after the relationship has naturally ended.
            if (player.isPassenger() || !player.getPassengers().isEmpty() || player.isSleeping()) {
                defer(server, request, "player-is-riding-or-sleeping");
                continue;
            }

            LAST_PLAYER_REFRESH.put(id, now);
            try {
                ServerPlayer replacement = refreshConnectedPlayer(server, player);
                if (replacement == null || server.getPlayerList().getPlayer(id) != replacement
                        || !replacement.serverLevel().dimension().equals(request.dimension())) {
                    throw new IllegalStateException("PlayerList.respawn did not leave the replacement in the original player session");
                }
                refreshed++;
                AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] completed vanilla player lifecycle refresh: player={} dimension={} entityId={} reason={} tick={} connectionKept=true",
                        id, replacement.serverLevel().dimension().location(), replacement.getId(), request.reason(), now);
            } catch (Throwable failure) {
                ServerPlayer current = server.getPlayerList().getPlayer(id);
                if (current != null && current.connection != null && current.connection.isAcceptingMessages()
                        && request.attempts() < MAX_REENTRY_ATTEMPTS) {
                    defer(server, new PlayerRefreshRequest(id, current.serverLevel().dimension(),
                            now, request.reason(), request.attempts() + 1), failure.toString());
                } else {
                    AliceMOD.LOGGER.error("[SOVEREIGN_WORLD_REENTRY] vanilla player refresh failed and will not force-register the player: player={} reason={}",
                            id, request.reason(), failure);
                }
            }
        }
    }

    private static boolean isIntegratedHost(MinecraftServer server) {
        return server != null && server.isSingleplayer() && !server.isDedicatedServer();
    }

    private static boolean requestIntegratedWorldRebuild(MinecraftServer server, ServerLevel affectedLevel,
            SovereignReentryPresentation presentation, UUID ownerId, String reason, int princessDelayTicks,
            boolean extendPrincessBatch) {
        if (!isIntegratedHost(server) || affectedLevel == null || !server.isSameThread()) return false;
        if (integratedHardReentryRequested) return true;
        String selectedReason = reason == null || reason.isBlank() ? "unspecified" : reason;
        try {
            String saveId = readSaveId(server);
            if (!isUsableSaveId(saveId)) {
                AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] rejected invalid active save id: '{}' (world shutdown not requested)", saveId);
                return false;
            }
            SovereignReentryPresentation selected = presentation == null
                    ? SovereignReentryPresentation.GENERIC : presentation;
            if (isCommittedPrincessBatch(saveId, ownerId)) {
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] duplicate rebuild absorbed into completed Princess batch: save={} owner={} incomingReason={}",
                        saveId, ownerId, reason);
                return true;
            }
            if (selected == SovereignReentryPresentation.PRINCESS && ownerId != null
                    && !matchesPrincessBatch(saveId, ownerId)) {
                princessBatchLatch = new PrincessBatchLatch(saveId, ownerId);
                NamelessPrincessAuthority.pauseAttackForWorldReentry(server, ownerId);
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] opened one Princess erasure batch: save={} owner={} reason={}",
                        saveId, ownerId, reason);
            }
            int boundedPrincessDelay = Math.max(PRINCESS_REENTRY_MIN_HANDOFF_TICKS,
                    Math.min(PRINCESS_REENTRY_MAX_DELAY_TICKS, princessDelayTicks <= 0
                            ? PRINCESS_REENTRY_FIXED_DELAY_TICKS : princessDelayTicks));
            if (pendingIntegratedReentry == null) {
                pendingIntegratedReentry = new PendingIntegratedReentry(saveId, selected, ownerId,
                        selectedReason, server.getTickCount(), boundedPrincessDelay);
            } else if (selected.priority() > pendingIntegratedReentry.presentation.priority()
                    || (selected == pendingIntegratedReentry.presentation
                        && pendingIntegratedReentry.ownerId == null && ownerId != null)) {
                pendingIntegratedReentry.presentation = selected;
                pendingIntegratedReentry.ownerId = ownerId;
                pendingIntegratedReentry.reason = selectedReason;
                pendingIntegratedReentry.requestedTick = server.getTickCount();
                pendingIntegratedReentry.princessDelayTicks = boundedPrincessDelay;
                pendingIntegratedReentry.quietTicks = 0;
                pendingIntegratedReentry.prepareSent = false;
                pendingIntegratedReentry.preparedPresentationId = -1;
            } else if (extendPrincessBatch && selected == SovereignReentryPresentation.PRINCESS
                    && pendingIntegratedReentry.presentation == SovereignReentryPresentation.PRINCESS
                    && (ownerId == null || pendingIntegratedReentry.ownerId == null
                        || ownerId.equals(pendingIntegratedReentry.ownerId))) {
                // A later player/managed/Entity operation joins the same batch. Extend the
                // fixed handoff only enough to preserve that operation's own visual window;
                // never wait for the target's removal or lookup confirmation.
                long elapsed = Math.max(0L, server.getTickCount() - pendingIntegratedReentry.requestedTick);
                int requiredTotal = (int)Math.min(PRINCESS_REENTRY_MAX_DELAY_TICKS,
                        elapsed + boundedPrincessDelay);
                pendingIntegratedReentry.princessDelayTicks = Math.max(
                        pendingIntegratedReentry.princessDelayTicks, requiredTotal);
                if (pendingIntegratedReentry.reason == null || pendingIntegratedReentry.reason.isBlank()) {
                    pendingIntegratedReentry.reason = selectedReason;
                }
            }
            AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] same-save rebuild queued: save={} presentation={} owner={} reason={} tick={}",
                    pendingIntegratedReentry.saveId, pendingIntegratedReentry.presentation,
                    pendingIntegratedReentry.ownerId, pendingIntegratedReentry.reason, server.getTickCount());
            // Open the presentation on the erase attempt. The Princess commit uses a fixed
            // delay from that attempt and never waits for final entity-removal confirmation.
            sendPrepareToIntegratedHost(server, pendingIntegratedReentry);
            return true;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] failed to request full integrated-world rebuild", failure);
        }
        return false;
    }

    /** Sends the screen-only stage immediately; the later hard packet commits unload/reopen. */
    private static void sendPrepareToIntegratedHost(MinecraftServer server, PendingIntegratedReentry pending) {
        if (server == null || pending == null || !server.isSameThread()) return;
        int presentationId = pending.presentation.networkId();
        if (pending.prepareSent && pending.preparedPresentationId == presentationId) return;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            if (player == null || player.connection == null
                    || !server.isSingleplayerOwner(player.getGameProfile())) continue;
            if (NetworkHandler.prepareIntegratedWorldReentry(player, pending.saveId, pending.presentation)) {
                pending.prepareSent = true;
                pending.preparedPresentationId = presentationId;
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] themed reconstruction screen dispatched before settle barrier: save={} player={} presentation={} tick={}",
                        pending.saveId, player.getUUID(), pending.presentation, server.getTickCount());
            } else {
                AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] failed to dispatch themed prepare screen to host player={}", player.getUUID());
            }
            return;
        }
    }

    /** Commits only after the origin-specific bounded grace period. Princess waves are deliberately not drained. */
    private static void tickIntegratedWorldReentry(MinecraftServer server) {
        updateCommittedPrincessBatch(server);
        PendingIntegratedReentry pending = pendingIntegratedReentry;
        if (pending == null) return;

        long now = server.getTickCount();
        if (integratedHardReentryRequested) {
            if (!pending.commitDispatchOutstanding
                    || now - pending.lastCommitDispatchTick < REENTRY_COMMIT_RETRY_DELAY_TICKS) return;
            integratedHardReentryRequested = false;
            pending.commitDispatchOutstanding = false;
            if (pending.commitDispatchAttempts >= MAX_REENTRY_COMMIT_DISPATCH_ATTEMPTS) {
                AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] commit packet was accepted by transport but the old integrated server did not stop; request released without marking reconstruction complete: save={} presentation={} attempts={}",
                        pending.saveId, pending.presentation, pending.commitDispatchAttempts);
                clearEntitySaveSuppression(server);
                if (princessBatchLatch != null && !princessBatchLatch.rebuildCommitted
                        && princessBatchLatch.saveId.equals(pending.saveId)) princessBatchLatch = null;
                pendingIntegratedReentry = null;
                return;
            }
            AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] no old-server stop acknowledgement; retrying same-save commit packet: save={} attempt={}/{} tick={}",
                    pending.saveId, pending.commitDispatchAttempts + 1,
                    MAX_REENTRY_COMMIT_DISPATCH_ATTEMPTS, now);
        }

        if (!isUsableSaveId(pending.saveId)) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] pending rebuild lost a valid save id; request discarded: '{}'", pending.saveId);
            pendingIntegratedReentry = null;
            if (princessBatchLatch != null && !princessBatchLatch.rebuildCommitted
                    && princessBatchLatch.saveId.equals(pending.saveId)) princessBatchLatch = null;
            return;
        }
        sendPrepareToIntegratedHost(server, pending);

        now = server.getTickCount();
        if (pending.presentation == SovereignReentryPresentation.PRINCESS) {
            // Commit on the next server ticks after the prepare-screen packet is sent. This
            // deliberately does not inspect Entity#isRemoved or any external removal manager.
            // Protected targets may remain; they cannot hold reconstruction open. The owner
            // is paused at the request boundary, and the short handoff only gives the client
            // a chance to receive/render the themed prepare screen before unload begins.
            // The bounded delay is tied to the accepted operation's presentation duration.
            pending.quietTicks++;
            if (pending.quietTicks < pending.princessDelayTicks) return;
        } else {
            boolean digitalWork = SovereignDigitalErasureService.hasActiveForOwner(pending.ownerId);
            boolean pendingActionWork = SovereignErasureService.hasPendingForOwner(pending.ownerId);
            boolean managedWork = SovereignManagedErasureService.hasActiveForOwner(pending.ownerId);
            boolean playerWork = NamelessPlayerErasureService.hasActiveForOwner(pending.ownerId);
            boolean ownerWork = digitalWork || pendingActionWork || managedWork || playerWork;
            long barrierAge = Math.max(0L, now - pending.requestedTick);
            if (ownerWork && barrierAge < MAX_BLADE_BARRIER_TICKS) {
                pending.quietTicks = 0;
                if (pending.lastBarrierLogTick == Long.MIN_VALUE
                        || now - pending.lastBarrierLogTick >= 40L) {
                    pending.lastBarrierLogTick = now;
                    AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] waiting for bounded blade work: save={} presentation={} owner={} digital={} actionPending={} managed={} player={} ageTicks={} maxWaitTicks={} tick={}",
                            pending.saveId, pending.presentation, pending.ownerId, digitalWork,
                            pendingActionWork, managedWork, playerWork, barrierAge, MAX_BLADE_BARRIER_TICKS, now);
                }
                return;
            }
            if (ownerWork) {
                AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] blade barrier reached bounded wait limit; rebuilding world: save={} presentation={} owner={} digital={} actionPending={} managed={} player={} ageTicks={} maxWaitTicks={}",
                        pending.saveId, pending.presentation, pending.ownerId, digitalWork,
                        pendingActionWork, managedWork, playerWork, barrierAge, MAX_BLADE_BARRIER_TICKS);
            }
            pending.quietTicks++;
            if (pending.quietTicks < 4) return;
        }

        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            if (player == null || player.connection == null
                    || !server.isSingleplayerOwner(player.getGameProfile())) continue;
            if (NetworkHandler.requestIntegratedWorldReentry(player, pending.saveId, pending.presentation)) {
                // The storage interception is armed only after the actual same-save
                // reconstruction packet was accepted by the integrated host connection.
                armEntitySaveSuppression(server, pending.saveId);
                integratedHardReentryRequested = true;
                pending.commitDispatchOutstanding = true;
                pending.lastCommitDispatchTick = server.getTickCount();
                pending.commitDispatchAttempts++;
                // Do not set PrincessBatchLatch.rebuildCommitted here. Channel acceptance
                // only confirms enqueueing; actual commit is the old server's stop event.
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] same-save commit packet sent; awaiting old integrated-server stop/save confirmation: save={} player={} presentation={} reason={} ownerQuietTicks={} attempt={}/{} tick={}",
                        pending.saveId, player.getUUID(), pending.presentation, pending.reason,
                        pending.quietTicks, pending.commitDispatchAttempts,
                        MAX_REENTRY_COMMIT_DISPATCH_ATTEMPTS, server.getTickCount());
                return;
            }
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] could not send maintenance/reopen request to host player={}", player.getUUID());
            return;
        }
        AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] waiting for integrated singleplayer host to be online: save={} presentation={}",
                pending.saveId, pending.presentation);
    }

    /** True while the current Princess volley is being collected into one re-entry batch. */
    public static boolean isPrincessBatchActive(MinecraftServer server, UUID ownerId) {
        return server != null && ownerId != null && server.isSameThread()
                && princessBatchLatch != null && ownerId.equals(princessBatchLatch.ownerId);
    }

    private static String readSaveId(MinecraftServer server) {
        if (server instanceof SovereignMinecraftServerStorageAccessor accessor) {
            var storage = accessor.alicemod$getStorageSource();
            return storage == null ? "" : storage.getLevelId();
        }
        return "";
    }

    private static boolean matchesPrincessBatch(String saveId, UUID ownerId) {
        return princessBatchLatch != null && ownerId != null
                && princessBatchLatch.ownerId.equals(ownerId)
                && princessBatchLatch.saveId.equals(saveId);
    }

    private static boolean isCommittedPrincessBatch(String saveId, UUID ownerId) {
        return matchesPrincessBatch(saveId, ownerId) && princessBatchLatch.rebuildCommitted;
    }

    /**
     * Retains the completed batch across a local server restart. Repeated callbacks from the
     * same still-running Princess volley are absorbed until all owner work and projectiles have
     * been quiet for a short window; later independent attacks can start a new batch normally.
     */
    private static void updateCommittedPrincessBatch(MinecraftServer server) {
        PrincessBatchLatch latch = princessBatchLatch;
        if (latch == null || server == null || !server.isSameThread()) return;
        String currentSave = readSaveId(server);
        if (!latch.saveId.equals(currentSave)) {
            princessBatchLatch = null;
            AliceMOD.LOGGER.info("[SOVEREIGN_HARD_REENTRY] discarded Princess batch latch after save changed: oldSave={} newSave={}",
                    latch.saveId, currentSave);
            return;
        }
        if (!latch.rebuildCommitted) return;

        UUID ownerId = latch.ownerId;
        latch.retainedTicks++;
        boolean ownerWork = SovereignDigitalErasureService.hasActiveForOwner(ownerId)
                || SovereignErasureService.hasPendingForOwner(ownerId)
                || SovereignManagedErasureService.hasActiveForOwner(ownerId)
                || NamelessPlayerErasureService.hasActiveForOwner(ownerId);
        boolean actionWork = false;
        for (ServerLevel level : server.getAllLevels()) {
            if (NamelessPrincessAuthority.isActionSequenceActive(level, ownerId)) {
                actionWork = true;
                break;
            }
            for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
                if (entity instanceof net.teramods.alicemod.util.PrincessProjectileEntity projectile
                        && !projectile.isRemoved() && ownerId.equals(projectile.getOwnerActorId())) {
                    actionWork = true;
                    break;
                }
            }
            if (actionWork) break;
        }

        if (ownerWork || actionWork) latch.quietTicks = 0;
        else latch.quietTicks++;
        if (latch.quietTicks >= PRINCESS_BATCH_RELEASE_QUIET_TICKS
                || latch.retainedTicks >= PRINCESS_BATCH_MAX_RETAIN_TICKS) {
            princessBatchLatch = null;
            AliceMOD.LOGGER.info("[SOVEREIGN_HARD_REENTRY] Princess batch released after one reconstruction: owner={} quietTicks={} retainedTicks={} release={}",
                    ownerId, latch.quietTicks, latch.retainedTicks,
                    latch.quietTicks >= PRINCESS_BATCH_RELEASE_QUIET_TICKS ? "quiet" : "bounded-timeout");
        }
    }

    private static boolean isPrincessActionActive(MinecraftServer server, UUID ownerId) {
        if (server == null || ownerId == null) return false;
        for (ServerLevel level : server.getAllLevels()) {
            if (NamelessPrincessAuthority.isActionSequenceActive(level, ownerId)) return true;
            // A final wave can still be in flight after its owning attack animation
            // ended. These projectiles can start additional delayed entity/manager
            // erasures, so wait for every loaded projectile carrying this Actor UUID.
            for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
                // A removed projectile that remains in a third-party manager's stale indexes
                // is precisely what the full rebuild is meant to clean up; it is not a live wave.
                if (entity == null || entity.isRemoved()) continue;
                if (entity instanceof net.teramods.alicemod.util.PrincessProjectileEntity projectile
                        && !projectile.isRemoved() && ownerId.equals(projectile.getOwnerActorId())) return true;
            }
        }
        return false;
    }

    private static boolean isUsableSaveId(String saveId) {
        return saveId != null && !saveId.isBlank()
                && !".".equals(saveId) && !"..".equals(saveId)
                && saveId.indexOf('/') < 0 && saveId.indexOf('\\') < 0;
    }

    private static void defer(MinecraftServer server, PlayerRefreshRequest request, String detail) {
        if (request.attempts() >= MAX_REENTRY_ATTEMPTS) {
            AliceMOD.LOGGER.error("[SOVEREIGN_WORLD_REENTRY] request exhausted retries: player={} detail={}",
                    request.playerId(), detail);
            return;
        }
        PlayerRefreshRequest retry = new PlayerRefreshRequest(request.playerId(), request.dimension(),
                server.getTickCount() + RETRY_DELAY_TICKS, request.reason(), request.attempts() + 1);
        if (QUEUED_PLAYERS.add(retry.playerId())) QUEUE.addLast(retry);
        AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] deferred player refresh: player={} attempt={} detail={}",
                retry.playerId(), retry.attempts(), detail);
    }

    private static ServerPlayer refreshConnectedPlayer(MinecraftServer server, ServerPlayer oldPlayer) {
        if (server.getPlayerList().getPlayer(oldPlayer.getUUID()) != oldPlayer)
            throw new IllegalStateException("PlayerList no longer owns the queued ServerPlayer instance");
        ServerGamePacketListenerImpl listener = oldPlayer.connection;
        if (listener == null || !listener.isAcceptingMessages())
            throw new IllegalStateException("player connection is no longer accepting messages");

        PlayerSnapshot snapshot = PlayerSnapshot.capture(oldPlayer);
        ServerLevel originalLevel = oldPlayer.serverLevel();

        // Remote dedicated servers cannot perform a same-save integrated-world restart.
        // Keep their fallback bounded to the existing vanilla PlayerList respawn route.
        oldPlayer.setRespawnPosition(originalLevel.dimension(), BlockPos.containing(
                snapshot.x, snapshot.y, snapshot.z), snapshot.yaw, true, false);

        ServerPlayer replacement;
        try {
            replacement = server.getPlayerList().respawn(oldPlayer, true);
        } catch (Throwable failure) {
            // If vanilla failed before completing the replacement, restore the real
            // respawn setting on whichever ServerPlayer is still authoritative.
            ServerPlayer current = server.getPlayerList().getPlayer(oldPlayer.getUUID());
            if (current != null) {
                current.setRespawnPosition(snapshot.respawnDimension, snapshot.respawnPosition,
                        snapshot.respawnAngle, snapshot.respawnForced, false);
                if (current != oldPlayer && current.connection == listener) listener.player = current;
            }
            throw failure;
        }
        if (replacement == null) throw new IllegalStateException("PlayerList.respawn returned null");

        // Vanilla's handleClientCommand normally assigns this field after respawn().
        // We are invoking the same PlayerList lifecycle from the server authority tick,
        // so perform that caller-owned handoff explicitly without replacing the network.
        replacement.connection = listener;
        listener.player = replacement;

        snapshot.restore(replacement);
        replacement.setRespawnPosition(snapshot.respawnDimension, snapshot.respawnPosition,
                snapshot.respawnAngle, snapshot.respawnForced, false);
        replacement.absMoveTo(snapshot.x, snapshot.y, snapshot.z, snapshot.yaw, snapshot.pitch);
        replacement.setDeltaMovement(snapshot.velocity);
        replacement.fallDistance = snapshot.fallDistance;
        replacement.hurtMarked = true;
        listener.teleport(snapshot.x, snapshot.y, snapshot.z, snapshot.yaw, snapshot.pitch);
        listener.resetPosition();
        if (listener.player != replacement || replacement.connection != listener)
            throw new IllegalStateException("active connection did not bind to the replacement ServerPlayer");

        replacement.connection.send(new ClientboundPlayerAbilitiesPacket(replacement.getAbilities()));
        replacement.getInventory().setChanged();
        replacement.inventoryMenu.broadcastChanges();
        if (replacement.containerMenu != replacement.inventoryMenu) replacement.containerMenu.broadcastChanges();
        server.getPlayerList().sendLevelInfo(replacement, originalLevel);
        server.getPlayerList().sendAllPlayerInfo(replacement);

        // Login events are intentionally NOT fired: those can grant first-login items
        // or perform one-time account operations. Re-run only the state restoration and
        // client synchronization that this in-world replacement actually needs.
        try {
            if (AliceTransformationService.isTransformed(replacement))
                AliceTransformationService.ensureAvatar(replacement);
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_WORLD_REENTRY] avatar resync failed for {}", replacement.getUUID(), failure);
        }
        try { DivineAegisService.onLogin(replacement); }
        catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_WORLD_REENTRY] Divine Aegis re-apply failed for {}", replacement.getUUID(), failure);
        }
        // PlayerRespawnEvent is emitted by the vanilla PlayerList transaction and
        // ServerEvents already performs SovereignPlayerActorService.onRespawn there.
        try { NamelessAegisProtection.onSoftReentry(replacement); }
        catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_WORLD_REENTRY] Aegis session rebind failed for {}", replacement.getUUID(), failure);
        }
        NetworkHandler.syncTo(replacement);
        try { NetworkHandler.syncTransformationsTo(replacement); }
        catch (Throwable failure) {
            AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] transformation sync failed for {}", replacement.getUUID(), failure);
        }
        try { NetworkHandler.syncDivineAegisTo(replacement); }
        catch (Throwable failure) {
            AliceMOD.LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] Divine Aegis sync failed for {}", replacement.getUUID(), failure);
        }
        return replacement;
    }

    private static final class PlayerSnapshot {
        private final double x, y, z;
        private final float yaw, pitch, fallDistance, health, absorption;
        private final Vec3 velocity;
        private final int airSupply, ticksFrozen, remainingFireTicks;
        private final boolean noGravity, invulnerable;
        private final Pose pose;
        private final CompoundTag persistentData;
        private final CompoundTag foodData;
        private final ResourceKey<Level> respawnDimension;
        private final BlockPos respawnPosition;
        private final float respawnAngle;
        private final boolean respawnForced;
        private final List<ItemStack> inventory;
        private final List<ItemStack> enderChest;
        private final List<MobEffectInstance> effects;
        private final int selectedSlot;
        private final boolean mayfly, flying, instabuild, abilityInvulnerable, mayBuild;
        private final float flyingSpeed, walkingSpeed;

        private PlayerSnapshot(ServerPlayer player) {
            x = player.getX(); y = player.getY(); z = player.getZ();
            yaw = player.getYRot(); pitch = player.getXRot();
            velocity = player.getDeltaMovement(); fallDistance = player.fallDistance;
            health = player.getHealth(); absorption = player.getAbsorptionAmount();
            airSupply = player.getAirSupply(); ticksFrozen = player.getTicksFrozen();
            remainingFireTicks = player.getRemainingFireTicks();
            noGravity = player.isNoGravity(); invulnerable = player.isInvulnerable();
            pose = player.getPose();
            persistentData = player.getPersistentData().copy();
            foodData = new CompoundTag();
            player.getFoodData().addAdditionalSaveData(foodData);
            respawnDimension = player.getRespawnDimension();
            respawnPosition = player.getRespawnPosition() == null ? null : player.getRespawnPosition().immutable();
            respawnAngle = player.getRespawnAngle(); respawnForced = player.isRespawnForced();
            inventory = snapshotContainer(player.getInventory());
            enderChest = snapshotContainer(player.getEnderChestInventory());
            effects = new ArrayList<>();
            for (MobEffectInstance effect : player.getActiveEffects()) effects.add(new MobEffectInstance(effect));
            selectedSlot = player.getInventory().selected;
            Abilities abilities = player.getAbilities();
            mayfly = abilities.mayfly; flying = abilities.flying; instabuild = abilities.instabuild;
            abilityInvulnerable = abilities.invulnerable; mayBuild = abilities.mayBuild;
            flyingSpeed = abilities.getFlyingSpeed(); walkingSpeed = abilities.getWalkingSpeed();
        }

        private static PlayerSnapshot capture(ServerPlayer player) { return new PlayerSnapshot(player); }

        private void restore(ServerPlayer player) {
            restoreContainer(player.getInventory(), inventory);
            restoreContainer(player.getEnderChestInventory(), enderChest);
            player.getInventory().selected = Math.max(0, Math.min(8, selectedSlot));
            player.getPersistentData().merge(persistentData.copy());
            player.getFoodData().readAdditionalSaveData(foodData.copy());
            player.setHealth(Math.max(0.0F, Math.min(player.getMaxHealth(), health)));
            player.setAbsorptionAmount(Math.max(0.0F, absorption));
            player.setAirSupply(airSupply);
            player.setTicksFrozen(ticksFrozen);
            player.setRemainingFireTicks(remainingFireTicks);
            player.setNoGravity(noGravity);
            player.setInvulnerable(invulnerable);
            player.setPose(pose == Pose.DYING ? Pose.STANDING : pose);
            for (MobEffectInstance effect : new ArrayList<>(player.getActiveEffects()))
                player.removeEffect(effect.getEffect());
            for (MobEffectInstance effect : effects) player.addEffect(new MobEffectInstance(effect));
            Abilities abilities = player.getAbilities();
            abilities.mayfly = mayfly; abilities.flying = flying; abilities.instabuild = instabuild;
            abilities.invulnerable = abilityInvulnerable; abilities.mayBuild = mayBuild;
            abilities.setFlyingSpeed(flyingSpeed); abilities.setWalkingSpeed(walkingSpeed);
        }

        private static List<ItemStack> snapshotContainer(Container container) {
            List<ItemStack> result = new ArrayList<>(container.getContainerSize());
            for (int i = 0; i < container.getContainerSize(); i++) result.add(container.getItem(i).copy());
            return result;
        }

        private static void restoreContainer(Container container, List<ItemStack> stacks) {
            container.clearContent();
            int count = Math.min(container.getContainerSize(), stacks.size());
            for (int i = 0; i < count; i++) container.setItem(i, stacks.get(i).copy());
            container.setChanged();
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (event == null || event.getServer() == null) return;
        endEntitySaveSuppressionForStop(event.getServer());
        PendingIntegratedReentry completedReentry = pendingIntegratedReentry;
        if (completedReentry != null && completedReentry.commitDispatchOutstanding) {
            if (completedReentry.presentation == SovereignReentryPresentation.PRINCESS
                    && completedReentry.ownerId != null) {
                if (!matchesPrincessBatch(completedReentry.saveId, completedReentry.ownerId)) {
                    princessBatchLatch = new PrincessBatchLatch(completedReentry.saveId, completedReentry.ownerId);
                }
                princessBatchLatch.rebuildCommitted = true;
                princessBatchLatch.quietTicks = 0;
            }
            AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] old integrated-server stop confirmed; same-save reconstruction lifecycle committed: save={} presentation={} attempts={}",
                    completedReentry.saveId, completedReentry.presentation, completedReentry.commitDispatchAttempts);
        }
        QUEUE.clear();
        QUEUED_PLAYERS.clear();
        LAST_PLAYER_REFRESH.clear();
        LAST_DIMENSION_REQUEST.clear();
        integratedHardReentryRequested = false;
        pendingIntegratedReentry = null;
        if (lastProcessedServer == event.getServer()) {
            lastProcessedServer = null;
            lastProcessedServerTick = Integer.MIN_VALUE;
        }
        // Do not clear princessBatchLatch here: this event fires between the stop and
        // same-save reopen, and the latch must absorb duplicate requests after reconnect.
    }
}
