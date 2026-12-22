package net.teramods.alicemod.sovereign;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.teramods.alicemod.mixin.SovereignPlayerActorServerLevelAccessor;
import net.teramods.alicemod.mixin.SovereignPlayerActorEntityManagerAccessor;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.sovereign.actor.SovereignPlayerActorRuntime;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.IdentityHashMap;

/**
 * Server authority and compatibility bridge for independent player Actor records.
 *
 * Each player has one stable UUID Actor record which survives reconnect, respawn, and
 * dimension changes. Game/network input is validated and mirrored into the record. The
 * ENTITYLESS_PLAYER_MODE_ENABLED capability restores the historical No Entity mode only
 * for the exact ServerPlayer whose Divine Aegis mode is active. Ordinary players remain in
 * vanilla's world indexes; the authenticated PlayerList session is never removed.
 */
public final class SovereignPlayerActorService {
    /**
     * Enable the Divine-only no-entity bridge. detachFromWorld() checks the per-player
     * DivineAegisService mode bit before detaching, and reattaches as soon as it turns off.
     * Actor identity, persistence, packets, and the authenticated PlayerList session remain.
     */
    private static final boolean ENTITYLESS_PLAYER_MODE_ENABLED = true;

    /** Exposed to the query/registration bridge Mixins so they become true no-ops while disabled. */
    public static boolean isEntitylessPlayerModeEnabled() {
        return ENTITYLESS_PLAYER_MODE_ENABLED;
    }
    private static final Map<UUID, SovereignPlayerActorRuntime.Snapshot> ACTIVE = new ConcurrentHashMap<>();
    /** Legacy bridge map kept only to recover sessions detached by an older runtime before this update. */
    private static final Map<UUID, ServerPlayer> DETACHED_PLAYERS = new ConcurrentHashMap<>();
    private static final Map<UUID, EntityInLevelCallback> DETACHED_CALLBACKS = new ConcurrentHashMap<>();
    /** Last chunk center for a legacy recovery session, retained for safe migration only. */
    private static final Map<UUID, Long> LAST_CHUNK_VIEW_POSITIONS = new ConcurrentHashMap<>();
    private static final Set<String> REPORTED_ENTITY_INDEX_ISSUES = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<IdentityHashMap<ServerPlayer, Integer>> DETACH_SCOPE =
            ThreadLocal.withInitial(IdentityHashMap::new);
    private static final ThreadLocal<IdentityHashMap<ServerPlayer, Integer>> REGISTRATION_SCOPE =
            ThreadLocal.withInitial(IdentityHashMap::new);

    private SovereignPlayerActorService() { }

    private static boolean alicemod$blockedForeignPlayerActorMutation(ServerPlayer player, String operation) {
        return player != null && SovereignActorIngressGate.shouldBlock(
                "divine-player-actor:" + player.getUUID(), operation);
    }

    private static boolean alicemod$blockedForeignPlayerActorManagerMutation(String operation) {
        return SovereignActorIngressGate.shouldBlock("divine-player-actor-manager", operation);
    }

    public static void onLogin(ServerPlayer player) {
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.onLogin")) return;
        if (player == null || player.getServer() == null) return;
        LAST_CHUNK_VIEW_POSITIONS.remove(player.getUUID());
        if (ENTITYLESS_PLAYER_MODE_ENABLED) auditVanillaEntityIndex(player, "login");
        try {
            SovereignPlayerActorSavedData data = SovereignPlayerActorSavedData.get(player.getServer());
            SovereignPlayerActorRuntime.Snapshot previous = data.get(player.getUUID());
            long tick = previous == null ? 1L : previous.logicalTick() + 1L;
            // The loaded vanilla player file is the compatibility input on login. The
            // persistent Actor identity/counters/action journal survive, while inventory
            // and authenticated connection data remain owned by Minecraft.
            SovereignPlayerActorRuntime.Snapshot state = capture(player, previous, tick, true);
            ACTIVE.put(player.getUUID(), state);
            data.put(state, true);
            NetworkHandler.broadcastPlayerActorState(player, state);
            syncTo(player);
            if (ENTITYLESS_PLAYER_MODE_ENABLED) detachFromWorld(player);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("Player Actor attach failed for {}; vanilla connection continues",
                    player.getGameProfile().getName(), failure);
        }
    }

    public static void onLogout(ServerPlayer player) {
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.onLogout")) return;
        if (player == null || player.getServer() == null) return;
        LAST_CHUNK_VIEW_POSITIONS.remove(player.getUUID());
        try {
            SovereignPlayerActorSavedData data = SovereignPlayerActorSavedData.get(player.getServer());
            SovereignPlayerActorRuntime.Snapshot previous = current(player, data);
            long tick = previous == null ? 1L : previous.logicalTick() + 1L;
            SovereignPlayerActorRuntime.Snapshot state = capture(player, previous, tick, false).withOnline(false);
            data.put(state, true);
            NetworkHandler.broadcastPlayerActorState(player, state);
            clearDetachedSession(player);
            ACTIVE.remove(player.getUUID());
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Player Actor logout checkpoint failed for {}", player.getUUID(), failure);
            ACTIVE.remove(player.getUUID());
        }
    }

    /** Public single-player checkpoint. External callers cannot submit Actor state. */
    public static void tick(ServerPlayer player) {
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.tick")) return;
        tickInternal(player);
    }

    /** Trusted server loop body; tickAll has already validated the AliceMOD call origin once. */
    private static void tickInternal(ServerPlayer player) {
        if (player == null || player.getServer() == null || player.isRemoved()) return;
        try {
            SovereignPlayerActorSavedData data = SovereignPlayerActorSavedData.get(player.getServer());
            SovereignPlayerActorRuntime.Snapshot previous = current(player, data);
            long tick = previous == null ? 1L : previous.logicalTick() + 1L;
            if (ENTITYLESS_PLAYER_MODE_ENABLED && tick % 200L == 0L) auditVanillaEntityIndex(player, "periodic");
            SovereignPlayerActorRuntime.Snapshot proposal = capture(player, previous, tick, true);
            SovereignPlayerActorRuntime.Snapshot accepted = validateProposal(player, previous, proposal);
            SovereignPlayerActorRuntime.Snapshot committed = SovereignPlayerActorRuntime.commit(previous, accepted);
            ACTIVE.put(player.getUUID(), committed);
            data.put(committed, previous == null || tick % 20L == 0L);
            if (ENTITYLESS_PLAYER_MODE_ENABLED) detachFromWorld(player);
            boolean divineStateChanged = previous == null || previous.divineMode() != committed.divineMode();
            if (divineStateChanged || tick % 2L == 0L)
                NetworkHandler.broadcastPlayerActorState(player, committed);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("Player Actor tick failed for {}; retaining compatibility endpoint state",
                    player.getUUID(), failure);
        }
    }

    public static void onDimensionChange(ServerPlayer player) {
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.onDimensionChange")) return;
        if (player == null || player.getServer() == null) return;
        LAST_CHUNK_VIEW_POSITIONS.remove(player.getUUID());
        try {
            SovereignPlayerActorSavedData data = SovereignPlayerActorSavedData.get(player.getServer());
            SovereignPlayerActorRuntime.Snapshot previous = current(player, data);
            long tick = previous == null ? 1L : previous.logicalTick() + 1L;
            SovereignPlayerActorRuntime.Snapshot state = capture(player, previous, tick, true)
                    .withAction("DIMENSION_CHANGE", null, tick);
            ACTIVE.put(player.getUUID(), state);
            data.put(state, true);
            NetworkHandler.broadcastPlayerActorState(player, state);
            if (ENTITYLESS_PLAYER_MODE_ENABLED) detachFromWorld(player);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Player Actor dimension transition checkpoint failed for {}", player.getUUID(), failure);
        }
    }

    public static void onRespawn(ServerPlayer player) {
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.onRespawn")) return;
        if (player == null || player.getServer() == null) return;
        LAST_CHUNK_VIEW_POSITIONS.remove(player.getUUID());
        try {
            SovereignPlayerActorSavedData data = SovereignPlayerActorSavedData.get(player.getServer());
            SovereignPlayerActorRuntime.Snapshot previous = current(player, data);
            long tick = previous == null ? 1L : previous.logicalTick() + 1L;
            // Stable player UUID keeps the Actor identity while vanilla provides a fresh
            // ServerPlayer compatibility endpoint after respawn.
            SovereignPlayerActorRuntime.Snapshot state = capture(player, previous, tick, true)
                    .withAction("RESPAWN", null, tick);
            ACTIVE.put(player.getUUID(), state);
            data.put(state, true);
            NetworkHandler.broadcastPlayerActorState(player, state);
            if (ENTITYLESS_PLAYER_MODE_ENABLED) detachFromWorld(player);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Player Actor respawn checkpoint failed for {}", player.getUUID(), failure);
        }
    }

    /**
     * ServerTick END Actor loop. Actor snapshots continue to be maintained from the
     * authenticated PlayerList roster; vanilla remains responsible for normal entity ticks.
     */
    public static void tickAll(MinecraftServer server) {
        if (alicemod$blockedForeignPlayerActorManagerMutation("SovereignPlayerActorService.tickAll")) return;
        if (server == null) return;
        List<ServerPlayer> players = List.copyOf(server.getPlayerList().getPlayers());
        for (ServerPlayer player : players) {
            if (player == null || player.isRemoved()) continue;
            // ServerPlayer.doTick is driven by its authenticated packet-listener session,
            // independently of EntityTickList registration. This pass commits Actor state.
            tickInternal(player);
        }
        if (ENTITYLESS_PLAYER_MODE_ENABLED) resolveActorCollisions(players);
    }

    /** Legacy contact bridge used only when the temporary Entityless switch is explicitly enabled. */
    private static void resolveActorCollisions(List<ServerPlayer> players) {
        if (players == null || players.isEmpty()) return;
        for (int i = 0; i < players.size(); i++) {
            ServerPlayer first = players.get(i);
            if (first == null || first.isRemoved() || !isDetached(first)) continue;
            for (int j = i + 1; j < players.size(); j++) {
                ServerPlayer second = players.get(j);
                if (second == null || second.isRemoved() || !isDetached(second)
                        || first.level() != second.level() || first.isPassenger() || second.isPassenger()) continue;
                if (first.getBoundingBox().intersects(second.getBoundingBox()))
                    separateActorPlayers((ServerLevel) first.level(), first, second);
            }
        }
    }

    private static void separateActorPlayers(ServerLevel level, ServerPlayer first, ServerPlayer second) {
        double dx = first.getX() - second.getX();
        double dz = first.getZ() - second.getZ();
        double distanceSqr = dx * dx + dz * dz;
        if (distanceSqr < 1.0E-8D) {
            dx = (first.getUUID().compareTo(second.getUUID()) < 0) ? 1.0D : -1.0D;
            dz = 0.0D;
            distanceSqr = 1.0D;
        }
        double distance = Math.sqrt(distanceSqr);
        double overlap = (first.getBbWidth() + second.getBbWidth()) * 0.5D - distance;
        if (overlap <= 0.0D) return;
        double amount = Math.min(0.18D, overlap * 0.5D + 0.001D);
        double nx = dx / distance;
        double nz = dz / distance;
        AABB firstMoved = first.getBoundingBox().move(nx * amount, 0.0D, nz * amount);
        AABB secondMoved = second.getBoundingBox().move(-nx * amount, 0.0D, -nz * amount);
        // Check block collision only. Entity collision queries intentionally include the
        // opposite Actor-backed player, so noCollision(entity, box) would see that player
        // and incorrectly reject both half-separation moves.
        boolean moveFirst = !level.getBlockCollisions(first, firstMoved).iterator().hasNext();
        boolean moveSecond = !level.getBlockCollisions(second, secondMoved).iterator().hasNext();
        if (moveFirst) first.setPos(first.getX() + nx * amount, first.getY(), first.getZ() + nz * amount);
        if (moveSecond) second.setPos(second.getX() - nx * amount, second.getY(), second.getZ() - nz * amount);
    }

    /** True only for an orphaned legacy session that still needs world-index recovery. */
    public static boolean isDetached(ServerPlayer player) {
        return ENTITYLESS_PLAYER_MODE_ENABLED && player != null
                && DETACHED_PLAYERS.get(player.getUUID()) == player
                && !isKnownToEntityManager(player);
    }

    /**
     * Reads both private index layers through the registered read-only Accessor Mixins.
     * UUID membership alone is not enough: the vanilla numeric entity lookup must point
     * to this exact ServerPlayer instance as well. Any accessor failure is fail-safe and
     * never authorizes detaching/replacing the live player.
     */
    private static Boolean readEntityManagerMembership(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) return Boolean.FALSE;
        try {
            if (!(level instanceof SovereignPlayerActorServerLevelAccessor levelAccessor)) {
                reportEntityIndexIssue("server-level-accessor", "ServerLevel Accessor Mixin is not applied");
                return null;
            }
            PersistentEntitySectionManager<Entity> manager = levelAccessor.alicemod$getEntityManager();
            if (manager == null || !(manager instanceof SovereignPlayerActorEntityManagerAccessor managerAccessor)) {
                reportEntityIndexIssue("entity-manager-accessor", "PersistentEntitySectionManager Accessor Mixin is not applied");
                return null;
            }
            Set<UUID> knownUuids = managerAccessor.alicemod$getKnownUuids();
            if (knownUuids == null) {
                reportEntityIndexIssue("known-uuids-null", "PersistentEntitySectionManager.knownUuids returned null");
                return null;
            }
            return knownUuids.contains(player.getUUID()) && level.getEntity(player.getId()) == player;
        } catch (RuntimeException | LinkageError failure) {
            reportEntityIndexIssue("accessor-read-failure", "Entity index Accessor read failed: " + failure);
            return null;
        }
    }

    /** Unknown membership is treated as present for ordinary detach/query decisions. */
    private static boolean isKnownToEntityManager(ServerPlayer player) {
        Boolean known = readEntityManagerMembership(player);
        return known == null || known;
    }

    /** Read-only index audit; intentional Divine Aegis detachment is not an integrity fault. */
    private static void auditVanillaEntityIndex(ServerPlayer player, String stage) {
        if (player == null || !(player.level() instanceof ServerLevel) || isDetached(player)) return;
        if (!isKnownToEntityManager(player)) {
            String key = "missing:" + player.getUUID();
            if (REPORTED_ENTITY_INDEX_ISSUES.add(key)) {
                AliceMOD.LOGGER.warn("[SOVEREIGN_ENTITY_INDEX] stage={} player={} is absent from the vanilla ServerLevel index; leaving vanilla state untouched",
                        stage, player.getGameProfile().getName());
            }
        }
    }

    private static void reportEntityIndexIssue(String key, String message) {
        if (REPORTED_ENTITY_INDEX_ISSUES.add(key)) {
            AliceMOD.LOGGER.error("[SOVEREIGN_ENTITY_INDEX] {}. Check alicemod.mixins.json registration and the Forge 1.20.1 refmap.",
                    message);
        }
    }

    public static boolean isDetaching(Entity entity) {
        if (!ENTITYLESS_PLAYER_MODE_ENABLED || !(entity instanceof ServerPlayer player)) return false;
        return DETACH_SCOPE.get().containsKey(player);
    }

    /** Used by the final EntitySectionManager insertion mixin. */
    public static boolean shouldRejectWorldRegistration(Entity entity) {
        if (!ENTITYLESS_PLAYER_MODE_ENABLED || !(entity instanceof ServerPlayer player)) return false;
        return DETACHED_PLAYERS.get(player.getUUID()) == player
                && DivineAegisService.isActive(player)
                && !REGISTRATION_SCOPE.get().containsKey(player);
    }

    /** Temporarily authorizes vanilla's own respawn/dimension insertion transaction. */
    public static void beginWorldRegistration(ServerPlayer player) {
        if (!ENTITYLESS_PLAYER_MODE_ENABLED) return;
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.beginWorldRegistration")) return;
        if (player == null) return;
        IdentityHashMap<ServerPlayer, Integer> scope = REGISTRATION_SCOPE.get();
        scope.put(player, scope.getOrDefault(player, 0) + 1);
    }

    public static void endWorldRegistration(ServerPlayer player) {
        if (!ENTITYLESS_PLAYER_MODE_ENABLED) return;
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.endWorldRegistration")) return;
        if (player == null) return;
        IdentityHashMap<ServerPlayer, Integer> scope = REGISTRATION_SCOPE.get();
        Integer depth = scope.get(player);
        if (depth == null) return;
        if (depth <= 1) scope.remove(player); else scope.put(player, depth - 1);
        if (scope.isEmpty()) REGISTRATION_SCOPE.remove();
    }

    /**
     * Historical Divine-only No Entity mode. The global flag merely enables the bridge;
     * the player-specific DivineAegisService check below is the actual authorization.
     * A non-divine player is always kept/recovered in the normal vanilla indexes.
     */
    public static boolean detachFromWorld(ServerPlayer player) {
        if (!ENTITYLESS_PLAYER_MODE_ENABLED) {
            // Migration safety: if a legacy detached session is encountered, prefer restoring
            // vanilla registration over leaving a player outside the normal Entity indexes.
            return player != null && DETACHED_PLAYERS.get(player.getUUID()) == player
                    && reattachToWorld(player);
        }
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.detachFromWorld")) return false;
        if (player == null || player.getServer() == null || !player.getServer().isSameThread()
                || player.isRemoved() || !(player.level() instanceof ServerLevel level)) return false;
        if (!DivineAegisService.isActive(player)) {
            reattachToWorld(player);
            return false;
        }
        UUID id = player.getUUID();
        try {
            if (DETACHED_PLAYERS.get(id) == player && !isKnownToEntityManager(player)) {
                ensureActorCallback(player);
                maintainDetachedChunkView(player, level);
                return true;
            }
            PersistentEntitySectionManager<Entity> manager =
                    ((SovereignPlayerActorServerLevelAccessor)(Object)level).alicemod$getEntityManager();
            SovereignPlayerActorEntityManagerAccessor access =
                    (SovereignPlayerActorEntityManagerAccessor)(Object)manager;
            IdentityHashMap<ServerPlayer, Integer> scope = DETACH_SCOPE.get();
            scope.put(player, scope.getOrDefault(player, 0) + 1);
            try {
                if (level.getEntity(player.getId()) == player) {
                    access.alicemod$stopTicking(player);
                    access.alicemod$stopTracking(player);
                }
                // Normal stopTracking removes the current section in O(1). Only perform the
                // defensive loaded-section sweep if its canonical UUID entry still remains.
                if (access.alicemod$getKnownUuids().contains(id)) {
                    EntitySectionStorage<Entity> storage = access.alicemod$getSectionStorage();
                    for (long chunkKey : storage.getAllChunksWithExistingSections().toLongArray()) {
                        storage.getExistingSectionPositionsInChunk(chunkKey).forEach(sectionKey -> {
                            EntitySection<Entity> section = storage.getSection(sectionKey);
                            if (section != null && section.remove(player) && section.isEmpty())
                                access.alicemod$removeSectionIfEmpty(sectionKey, section);
                        });
                    }
                }
                access.alicemod$getKnownUuids().remove(id);
            } finally {
                Integer depth = scope.get(player);
                if (depth == null || depth <= 1) scope.remove(player); else scope.put(player, depth - 1);
                if (scope.isEmpty()) DETACH_SCOPE.remove();
            }
            boolean absent = !access.alicemod$getKnownUuids().contains(id);
            if (absent) {
                ensureActorCallback(player);
                maintainDetachedChunkView(player, level);
                return true;
            }
            AliceMOD.LOGGER.error("Player Actor could not detach {} from ServerLevel EntityLookup; keeping vanilla safety fallback",
                    player.getGameProfile().getName());
            DETACHED_PLAYERS.remove(id, player);
            return false;
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("Player Actor world detachment failed for {}; the connection endpoint remains registered",
                    player.getGameProfile().getName(), failure);
            DETACHED_PLAYERS.remove(id, player);
            return false;
        }
    }

    /**
     * Restores the historical ServerLevel player-registration path after Divine Aegis ends.
     * The exact connected ServerPlayer and PlayerList session are retained; the vanilla
     * ServerLevel wrapper restores entity tracking, chunk tracking and its manager callback.
     */
    public static boolean reattachToWorld(ServerPlayer player) {
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.reattachToWorld")) return false;
        if (player == null || player.getServer() == null || !player.getServer().isSameThread()
                || player.isRemoved() || !(player.level() instanceof ServerLevel level)) return false;
        UUID id = player.getUUID();
        if (DETACHED_PLAYERS.get(id) != player) return true;
        LAST_CHUNK_VIEW_POSITIONS.remove(id);
        try {
            Boolean membership = readEntityManagerMembership(player);
            if (membership == null) {
                ensureActorCallback(player);
                boolean queued = SovereignWorldReentryService.requestPlayer(
                        player.getServer(), player, "divine-aegis-entityless-reattach-index-unavailable");
                AliceMOD.LOGGER.error("Divine Aegis exit could not inspect entity-manager membership for {}; lifecycle fallback queued={}",
                        player.getGameProfile().getName(), queued);
                return false;
            }
            if (membership) {
                DETACHED_PLAYERS.remove(id, player);
                DETACHED_CALLBACKS.remove(id);
                return true;
            }

            // Keep DETACHED_PLAYERS until the manager verifies this same ServerPlayer.
            // ServerLevel.addNewPlayer is the historical 1.1.54-1.1.65 restoration path;
            // it restores the full ServerLevel tracking callbacks, not only UUID membership.
            DETACHED_CALLBACKS.remove(id);
            player.setLevelCallback(EntityInLevelCallback.NULL);
            beginWorldRegistration(player);
            try {
                level.addNewPlayer(player);
            } finally {
                endWorldRegistration(player);
            }
            Boolean restored = readEntityManagerMembership(player);
            if (!Boolean.TRUE.equals(restored)) {
                ensureActorCallback(player);
                boolean queued = restored == null && SovereignWorldReentryService.requestPlayer(
                        player.getServer(), player, "divine-aegis-entityless-reattach-verification-failed");
                AliceMOD.LOGGER.error("Divine Aegis exit could not verify ServerLevel registration for {}; fallback queued={}",
                        player.getGameProfile().getName(), queued);
                return false;
            }
            DETACHED_PLAYERS.remove(id, player);
            DETACHED_CALLBACKS.remove(id);
            LAST_CHUNK_VIEW_POSITIONS.remove(id);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            ensureActorCallback(player);
            AliceMOD.LOGGER.error("Divine Aegis exit could not reattach {}; the authenticated session remains active and retry will continue",
                    player.getGameProfile().getName(), failure);
            return false;
        }
    }

    /** Called on the server immediately after the Divine Aegis mode bit changes. */
    public static void onDivineAegisChanged(ServerPlayer player) {
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.onDivineAegisChanged")) return;
        if (player == null || player.isRemoved()) return;
        tickInternal(player);
    }

    /** Legacy chunk-view refresh retained only while recovering an old detached session. */
    private static void maintainDetachedChunkView(ServerPlayer player, ServerLevel level) {
        if (player == null || level == null || player.isRemoved()
                || DETACHED_PLAYERS.get(player.getUUID()) != player
                || !DivineAegisService.isActive(player)) return;
        UUID id = player.getUUID();
        try {
            long currentChunk = player.chunkPosition().toLong();
            Long previousChunk = LAST_CHUNK_VIEW_POSITIONS.get(id);
            if (previousChunk == null || previousChunk.longValue() != currentChunk) {
                level.getChunkSource().move(player);
                LAST_CHUNK_VIEW_POSITIONS.put(id, currentChunk);
            }
        } catch (RuntimeException | LinkageError failure) {
            // Do not mark a failed move as synchronized; retry it on the next Actor tick.
            LAST_CHUNK_VIEW_POSITIONS.remove(id);
            AliceMOD.LOGGER.warn("Legacy detached-player chunk-view update failed for {}; retaining vanilla view-distance settings",
                    player.getGameProfile().getName(), failure);
        }
    }

    private static void ensureActorCallback(ServerPlayer player) {
        UUID id = player.getUUID();
        EntityInLevelCallback callback = DETACHED_CALLBACKS.get(id);
        // Respawn creates a fresh ServerPlayer object with the same UUID. Never reuse a
        // callback that still closes over the previous session object.
        if (callback == null || (DETACHED_PLAYERS.containsKey(id) && DETACHED_PLAYERS.get(id) != player)) {
            callback = new EntityInLevelCallback() {
                @Override public void onMove() {
                    // Deliberately do not invoke EntitySectionManager movement bookkeeping.
                    // ServerTick END samples the finished ServerPlayer connection input,
                    // validates it, and commits the canonical Actor snapshot exactly once.
                }

                @Override public void onRemove(Entity.RemovalReason reason) {
                    DETACHED_PLAYERS.remove(id, player);
                    DETACHED_CALLBACKS.remove(id, this);
                    LAST_CHUNK_VIEW_POSITIONS.remove(id);
                    // Vanilla's dimension/respawn transaction must be able to attach the
                    // connection shell to its destination ServerLevel before legacy recovery completes.
                    player.setLevelCallback(EntityInLevelCallback.NULL);
                }
            };
            DETACHED_CALLBACKS.put(id, callback);
        }
        player.setLevelCallback(callback);
        DETACHED_PLAYERS.put(id, player);
    }

    /** Clear static Actor/session bridges when an integrated or dedicated server stops. */
    public static void onServerStopped(MinecraftServer server) {
        if (alicemod$blockedForeignPlayerActorManagerMutation("SovereignPlayerActorService.onServerStopped")) return;
        try {
            for (ServerPlayer player : List.copyOf(DETACHED_PLAYERS.values())) clearDetachedSession(player);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Player Actor shutdown cleanup encountered an error", failure);
        } finally {
            ACTIVE.clear();
            DETACHED_PLAYERS.clear();
            DETACHED_CALLBACKS.clear();
            LAST_CHUNK_VIEW_POSITIONS.clear();
            REPORTED_ENTITY_INDEX_ISSUES.clear();
            DETACH_SCOPE.remove();
            REGISTRATION_SCOPE.remove();
        }
    }

    private static void clearDetachedSession(ServerPlayer player) {
        if (player == null) return;
        UUID id = player.getUUID();
        DETACHED_PLAYERS.remove(id, player);
        DETACHED_CALLBACKS.remove(id);
        LAST_CHUNK_VIEW_POSITIONS.remove(id);
        if (!player.isRemoved()) player.setLevelCallback(EntityInLevelCallback.NULL);
    }

    public static void recordAction(ServerPlayer player, String action, UUID target) {
        if (alicemod$blockedForeignPlayerActorMutation(player, "SovereignPlayerActorService.recordAction")) return;
        if (player == null || player.getServer() == null) return;
        try {
            SovereignPlayerActorSavedData data = SovereignPlayerActorSavedData.get(player.getServer());
            SovereignPlayerActorRuntime.Snapshot previous = current(player, data);
            long tick = previous == null ? 1L : previous.logicalTick();
            SovereignPlayerActorRuntime.Snapshot base = previous == null
                    ? capture(player, null, tick, true) : previous;
            SovereignPlayerActorRuntime.Snapshot next = base.withAction(action, target, tick);
            ACTIVE.put(player.getUUID(), next);
            data.put(next, true);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.debug("Player Actor action journal failed for {}: {}", player.getUUID(), failure.toString());
        }
    }

    public static SovereignPlayerActorRuntime.Snapshot snapshot(ServerPlayer player) {
        if (player == null) return null;
        SovereignPlayerActorRuntime.Snapshot active = ACTIVE.get(player.getUUID());
        if (active != null) return active;
        if (player.getServer() == null) return null;
        try {
            SovereignPlayerActorRuntime.Snapshot stored = SovereignPlayerActorSavedData.get(player.getServer()).get(player.getUUID());
            if (stored != null && stored.online()) ACTIVE.putIfAbsent(player.getUUID(), stored);
            return stored;
        } catch (RuntimeException | LinkageError ignored) { return null; }
    }

    public static SovereignPlayerActorRuntime.Snapshot snapshot(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) return null;
        SovereignPlayerActorRuntime.Snapshot active = ACTIVE.get(playerId);
        if (active != null) return active;
        try { return SovereignPlayerActorSavedData.get(server).get(playerId); }
        catch (RuntimeException | LinkageError ignored) { return null; }
    }

    /** Canonical Actor position used by abilities and divine movement. */
    public static Vec3 actorPosition(ServerPlayer player) {
        SovereignPlayerActorRuntime.Snapshot state = snapshot(player);
        if (state == null || player == null
                || !state.dimension().equals(player.level().dimension().location().toString()))
            return player == null ? Vec3.ZERO : player.position();
        return new Vec3(state.x(), state.y(), state.z());
    }

    /** Canonical Actor look direction used by abilities and aiming. */
    public static Vec3 actorLook(ServerPlayer player) {
        SovereignPlayerActorRuntime.Snapshot state = snapshot(player);
        if (state == null || player == null
                || !state.dimension().equals(player.level().dimension().location().toString()))
            return player == null ? new Vec3(0.0D, 0.0D, 1.0D) : player.getLookAngle().normalize();
        double yaw = Math.toRadians(state.yaw());
        double pitch = Math.toRadians(state.pitch());
        double cosPitch = Math.cos(pitch);
        return new Vec3(-Math.sin(yaw) * cosPitch, -Math.sin(pitch), Math.cos(yaw) * cosPitch).normalize();
    }

    public static List<SovereignPlayerActorRuntime.Snapshot> onlineActors(MinecraftServer server) {
        if (server == null) return List.of();
        ArrayList<SovereignPlayerActorRuntime.Snapshot> result = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            SovereignPlayerActorRuntime.Snapshot state = snapshot(player);
            if (state != null && state.online()) result.add(state);
        }
        result.sort(Comparator.comparing(state -> state.playerId().toString()));
        return List.copyOf(result);
    }

    /** Re-send the current Actor directory to a newly logged-in client. */
    public static void syncTo(ServerPlayer receiver) {
        if (receiver == null || receiver.getServer() == null) return;
        for (SovereignPlayerActorRuntime.Snapshot state : onlineActors(receiver.getServer()))
            NetworkHandler.sendPlayerActorState(receiver, state);
    }

    private static SovereignPlayerActorRuntime.Snapshot current(ServerPlayer player, SovereignPlayerActorSavedData data) {
        SovereignPlayerActorRuntime.Snapshot state = ACTIVE.get(player.getUUID());
        return state != null ? state : data.get(player.getUUID());
    }

    /**
     * The Actor journal observes the already-authoritative vanilla ServerPlayer state.
     * It must never roll back normal movement, teleports, riding, elytra travel, world-border
     * handling, inventory selection, or any other vanilla action.
     */
    private static SovereignPlayerActorRuntime.Snapshot validateProposal(ServerPlayer player,
            SovereignPlayerActorRuntime.Snapshot previous,
            SovereignPlayerActorRuntime.Snapshot proposal) {
        return proposal;
    }

    private static SovereignPlayerActorRuntime.Snapshot capture(ServerPlayer player,
            SovereignPlayerActorRuntime.Snapshot previous, long tick, boolean online) {
        boolean divine = DivineAegisService.isActive(player);
        float maxHealth = Math.max(1.0F, player.getMaxHealth());
        Vec3 velocity = player.getDeltaMovement();
        // Record the values vanilla currently owns. Divine mode is a protection/rendering
        // state, not permission for the Actor mirror to refill hunger/air, clear fire/freeze,
        // reset the selected slot, move the player, or replace the player's alive state.
        return new SovereignPlayerActorRuntime.Snapshot(
                player.getUUID(), player.level().dimension().location().toString(),
                player.getX(), player.getY(), player.getZ(),
                velocity.x, velocity.y, velocity.z,
                player.getYRot(), player.getXRot(), Math.max(0.0F, player.getHealth()), maxHealth,
                player.getAbsorptionAmount(), player.getFoodData().getFoodLevel(),
                player.getFoodData().getSaturationLevel(), player.getAirSupply(),
                player.getInventory().selected, player.getRemainingFireTicks(), player.getTicksFrozen(),
                player.onGround(), player.isSprinting(), player.isShiftKeyDown(), player.getAbilities().flying,
                player.getAbilities().mayfly, player.getAbilities().getFlyingSpeed(), player.isNoGravity(),
                divine || player.isInvulnerable(), player.isAlive(), divine, false, online,
                tick, previous == null ? 0L : previous.lastActionTick(),
                previous == null ? "LOGIN" : previous.lastAction(),
                previous == null ? null : previous.combatTarget());
    }

}
