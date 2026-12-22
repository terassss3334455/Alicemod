package net.teramods.alicemod.sovereign;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.item.NamelessAegisChestplate;
import net.teramods.alicemod.mixin.NamelessAegisRemovalReasonAccessorMixin;
import net.teramods.alicemod.uecs.UECS;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative protection policy for Nameless Aegis wearers.
 *
 * The armor is attuned to a player's current server session the first time it is
 * observed in the chest slot. Damage, death, inventory and movement protection remain
 * attuned until that player actually leaves the server. The server watchdog is driven by a
 * MinecraftServer mixin rather than a Forge event subscriber, so removing Forge
 * listeners does not remove the watch itself.
 */
public final class NamelessAegisProtection {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, ServerPlayer> WATCHED = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_TICKED = new ConcurrentHashMap<>();
    private static final Map<UUID, Float> LAST_GOOD_HEALTH = new ConcurrentHashMap<>();
    private static final Set<UUID> SESSION_ATTUNED = ConcurrentHashMap.newKeySet();
    /** Exact players whose Princess terminal death was observed; cleared on respawn/logout/server replacement. */
    private static final Set<UUID> PRINCESS_TERMINATION_COMMITTED = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> RESTORE_WARNED = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<IdentityHashMap<Entity, Integer>> DIMENSION_TRANSFERS =
            ThreadLocal.withInitial(IdentityHashMap::new);
    private static final ThreadLocal<IdentityHashMap<Player, Integer>> PLAYER_LIST_LIFECYCLE =
            ThreadLocal.withInitial(IdentityHashMap::new);
    private static volatile int healthAccessorId = -1;
    private static volatile MinecraftServer activeServer;
    private static volatile long serverTickSerial;
    private static volatile boolean serverEntityTickBridgeSeen;

    private NamelessAegisProtection() { }

    /** Prevent attributable foreign JARs from rewriting the Aegis session/watchdog state. */
    private static boolean alicemod$blockedForeignAegisMutation(String operation) {
        return NamelessAegisForeignJarGate.shouldBlockManagedActorMutation(
                NamelessAegisProtection.class, "nameless-aegis-session-runtime", "alicemod", operation);
    }

    public static boolean isCurrentlyWearing(Player player) {
        if (player == null) return false;
        try {
            return NamelessAegisChestplate.protects(player);
        } catch (NullPointerException inventoryNotInitializedYet) {
            // Entity#setPos can run from the Entity superclass constructor, before
            // Player has created its Inventory. During that brief construction
            // window getItemBySlot() dereferences the still-null inventory field.
            // Treat the not-yet-constructed player as not attuned; the normal
            // server tick will detect the chestplate after Player initialization.
            return false;
        }
    }

    /**
     * Death protection follows the server-attuned chestplate session, not just the current slot.
     * Once the wearer is attuned, later forced equipment changes cannot reopen the death path.
     */
    public static boolean isDeathProtected(Entity entity) {
        if (isPrincessTerminationAllowed(entity)) return false;
        return isSessionProtected(entity);
    }

    /**
     * Death protection is yielded only for one exact target while the Princess-owned
     * finalizer is on the stack, or briefly after that target's death was observed.
     */
    private static boolean isPrincessTerminationAllowed(Entity entity) {
        if (!(entity instanceof Player player)) return false;
        if (NamelessPlayerErasureService.isAuthorizedPrincessFinalizing(player)) return true;
        return PRINCESS_TERMINATION_COMMITTED.contains(player.getUUID());
    }

    public static void markPrincessTerminationCommitted(ServerPlayer player) {
        if (player == null) return;
        PRINCESS_TERMINATION_COMMITTED.add(player.getUUID());
        LOGGER.info("[SOVEREIGN_AEGIS] yielded death/registration repair for confirmed Princess terminal lifecycle: player={}",
                player.getUUID());
    }

    public static void clearPrincessTerminationCommitted(Player player) {
        if (player != null) PRINCESS_TERMINATION_COMMITTED.remove(player.getUUID());
    }

    public static void clearAllPrincessTerminationCommits() {
        PRINCESS_TERMINATION_COMMITTED.clear();
    }

    /**
     * Complete damage gate for an attuned wearer. The attuned protection rejects every damage source;
     * AliceMOD-owned entities can still select the player through the dedicated target policy.
     */
    public static boolean shouldBlockDamage(Entity victim, net.minecraft.world.damagesource.DamageSource source) {
        return isSessionProtected(victim) && !isPrincessTerminationAllowed(victim);
    }

    /** Vanilla and third-party target selectors must not consider an attuned wearer hostile/attackable. */
    public static boolean shouldRejectExternalTarget(Entity attacker, Entity target) {
        if (!(target instanceof Player player) || !isSessionProtected(player)) return false;
        return !isAliceModOwnedEntity(attacker);
    }

    /** Blocks harmful status effects from every non-AliceMOD source; divine mode blocks all effects. */
    public static boolean shouldBlockEffect(Entity victim, MobEffectInstance effect, Entity source) {
        if (!(victim instanceof Player player) || !isSessionProtected(player) || effect == null) return false;
        boolean divine = DivineAegisService.isActive(player);
        if (!divine && effect.getEffect().getCategory() != MobEffectCategory.HARMFUL) return false;
        if (!isAliceModOwnedEntity(source)) return true;
        return NamelessAegisForeignJarGate.shouldBlock(player, "LivingEntity.addEffect");
    }

    /** Prevent direct setHealth / synchronized-health writes from lowering an attuned player's HP. */
    public static boolean shouldBlockHealthDecrease(Entity entity, float requestedHealth) {
        if (!(entity instanceof Player player) || !isSessionProtected(player)
                || isPrincessTerminationAllowed(player)) return false;
        if (!Float.isFinite(requestedHealth)) return true;
        float current = player.getHealth();
        return Float.isFinite(current) && requestedHealth + 1.0E-4F < current;
    }

    /** True when the entity belongs to this mod, without any third-party mod-name checks. */
    private static boolean isAliceModOwnedEntity(Entity entity) {
        if (entity == null) return false;
        try {
            var key = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (key != null && "alicemod".equals(key.getNamespace())) return true;
        } catch (Throwable ignored) { }
        return entity.getClass().getName().startsWith("net.teramods.alicemod.")
                || NamelessPrincessDomain.contains(entity);
    }

    /** Non-death protection survives forced slot/inventory removal for the current session. */
    public static boolean isSessionProtected(Entity entity) {
        if (!(entity instanceof Player player)) return false;
        if (player.level().isClientSide) return isCurrentlyWearing(player);
        UUID id;
        try { id = player.getUUID(); } catch (Throwable notReady) { return false; }
        if (isCurrentlyWearing(player) || DivineAegisService.isActive(player)) {
            SESSION_ATTUNED.add(id);
            try { LAST_GOOD_HEALTH.putIfAbsent(id, player.getHealth()); } catch (Throwable ignored) { }
            return true;
        }
        return SESSION_ATTUNED.contains(id);
    }

    public static boolean isProtectedEntity(Entity entity) {
        return isSessionProtected(entity);
    }

    public static boolean isPlayerEntityDeletionForbidden(Entity entity) {
        if (!(entity instanceof Player player) || isPrincessTerminationAllowed(player)
                || !isSessionProtected(player)) return false;
        return !isPlayerListLifecycleAllowed(player) && !isDimensionTransferAllowed(player);
    }

    /** Used by Entity.remove / setRemoved; unlike manager callbacks, null is a direct delete request. */
    public static boolean shouldBlockEntityRemovalCall(Entity entity, Entity.RemovalReason reason) {
        if (entity instanceof Player player && isPrincessTerminationAllowed(player)) return false;
        if (entity instanceof Player player && isSessionProtected(player)) {
            if (reason == null) return isPlayerEntityDeletionForbidden(player);
            if (isPlayerListLifecycleAllowed(player)) return false;
            if (reason == Entity.RemovalReason.CHANGED_DIMENSION) return !isDimensionTransferAllowed(player);
            // A connected, attuned player cannot be hidden from the server by pretending to unload a chunk.
            return true;
        }
        return false;
    }

    /** Used by section/manager bookkeeping, where a null reason can mean a normal section move. */
    public static boolean shouldBlockRemoval(Entity entity, Entity.RemovalReason reason) {
        if (!(entity instanceof Player player) || isPrincessTerminationAllowed(player)
                || !isSessionProtected(player)) return false;
        if (reason == null) return false;
        if (isPlayerListLifecycleAllowed(player)) return false;
        if (reason == Entity.RemovalReason.CHANGED_DIMENSION) return !isDimensionTransferAllowed(player);
        return true;
    }

    public static boolean shouldBlockDirectEntityDeletion(Entity entity) {
        return entity instanceof Player player && isPlayerEntityDeletionForbidden(player);
    }

    public static boolean shouldBlockEntityManagerRemoval(Entity entity) {
        if (!(entity instanceof Player player) || isPrincessTerminationAllowed(player)
                || !isSessionProtected(player)) return false;
        Entity.RemovalReason reason = rawRemovalReason(entity);
        if (reason == null) return isPlayerEntityDeletionForbidden(player);
        return shouldBlockRemoval(entity, reason);
    }

    public static Entity.RemovalReason rawRemovalReason(Entity entity) {
        if (entity == null) return null;
        try {
            return ((NamelessAegisRemovalReasonAccessorMixin)(Object)entity).alicemod$getRemovalReasonRaw();
        } catch (Throwable unavailableDuringConstruction) {
            return null;
        }
    }

    public static boolean rawIsRemoved(Entity entity) {
        return entity != null && rawRemovalReason(entity) != null;
    }

    public static boolean shouldHideRemovedState(Entity entity) {
        return entity instanceof Player player && !isPrincessTerminationAllowed(player)
                && isSessionProtected(player) && shouldBlockRemoval(entity, rawRemovalReason(entity));
    }

    public static void beginDimensionTransfer(Entity entity) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.beginDimensionTransfer")) return;
        NamelessPrincessDomain.invalidateAegisWearerCache(entity);
        if (!(entity instanceof Player player) || !isSessionProtected(player)) return;
        IdentityHashMap<Entity, Integer> values = DIMENSION_TRANSFERS.get();
        values.put(entity, values.getOrDefault(entity, 0) + 1);
    }

    public static void endDimensionTransfer(Entity entity) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.endDimensionTransfer")) return;
        NamelessPrincessDomain.invalidateAegisWearerCache(entity);
        IdentityHashMap<Entity, Integer> values = DIMENSION_TRANSFERS.get();
        Integer depth = values.get(entity);
        if (depth == null) return;
        if (depth <= 1) values.remove(entity); else values.put(entity, depth - 1);
        if (values.isEmpty()) DIMENSION_TRANSFERS.remove();
    }

    private static boolean isDimensionTransferAllowed(Entity entity) {
        return DIMENSION_TRANSFERS.get().containsKey(entity);
    }

    /** foreign leave-level listeners must not detach a still-connected attuned player. */
    public static boolean shouldBlockForeignLeaveEvent(Entity entity) {
        return entity instanceof Player player && !isPrincessTerminationAllowed(player)
                && isSessionProtected(player)
                && !isPlayerListLifecycleAllowed(player) && !isDimensionTransferAllowed(player);
    }

    public static boolean isHealthDataAccessor(int accessorId) {
        return healthAccessorId >= 0 && accessorId == healthAccessorId;
    }

    public static void beginPlayerListLifecycle(Player player) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.beginPlayerListLifecycle")) return;
        NamelessPrincessDomain.invalidateAegisWearerCache(player);
        if (player == null || !isSessionProtected(player)) return;
        IdentityHashMap<Player, Integer> values = PLAYER_LIST_LIFECYCLE.get();
        values.put(player, values.getOrDefault(player, 0) + 1);
    }

    public static void endPlayerListLifecycle(Player player) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.endPlayerListLifecycle")) return;
        NamelessPrincessDomain.invalidateAegisWearerCache(player);
        if (player == null) return;
        IdentityHashMap<Player, Integer> values = PLAYER_LIST_LIFECYCLE.get();
        Integer depth = values.get(player);
        if (depth == null) return;
        if (depth <= 1) values.remove(player); else values.put(player, depth - 1);
        if (values.isEmpty()) PLAYER_LIST_LIFECYCLE.remove();
    }

    private static boolean isPlayerListLifecycleAllowed(Player player) {
        return PLAYER_LIST_LIFECYCLE.get().containsKey(player);
    }

    public static void registerHealthAccessor(net.minecraft.network.syncher.EntityDataAccessor<Float> accessor) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.registerHealthAccessor")) return;
        if (accessor != null) healthAccessorId = accessor.getId();
    }

    public static boolean shouldRejectHealthDataWrite(Entity owner, int accessorId, Object newValue) {
        if (!(owner instanceof Player player) || player.level().isClientSide
                || !isSessionProtected(player) || accessorId != healthAccessorId
                || !(newValue instanceof Number number)) return false;
        return shouldBlockHealthDecrease(player, number.floatValue());
    }

    public static void repairRejectedHealthDataWrite(Entity owner) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.repairRejectedHealthDataWrite")) return;
        if (owner instanceof Player player && isSessionProtected(player)) {
            float health = player.getHealth();
            float restore = LAST_GOOD_HEALTH.getOrDefault(player.getUUID(), Math.max(1.0F, player.getMaxHealth()));
            if (!Float.isFinite(health) || health + 1.0E-4F < restore) player.setHealth(Math.max(1.0F, restore));
        }
    }

    public static boolean isSanePosition(Entity entity, double x, double y, double z) {
        if (!(entity instanceof Player player) || !isSessionProtected(player)) return true;
        try {
            if (!(player.level() instanceof ServerLevel level) || level.getEntity(player.getId()) != player) return true;
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return false;
            if (Math.abs(x) > 29_999_984.0D || Math.abs(z) > 29_999_984.0D) return false;
            return y >= level.getMinBuildHeight() - 64.0D && y <= level.getMaxBuildHeight() + 64.0D;
        } catch (Throwable transferOrConstructionWindow) {
            return true;
        }
    }

    public static void markPlayerTicked(Player player) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.markPlayerTicked")) return;
        if (player == null || player.level().isClientSide) return;
        serverEntityTickBridgeSeen = true;
        if (!isSessionProtected(player)) return;
        if (player instanceof ServerPlayer serverPlayer) {
            UUID id = player.getUUID();
            WATCHED.put(id, serverPlayer);
            LAST_TICKED.put(id, serverTickSerial);
        }
    }

    /** Called by the ServerLevel @Redirect after a real entity tick invocation. */
    public static void markServerEntityTickCompleted(Entity entity) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.markServerEntityTickCompleted")) return;
        serverEntityTickBridgeSeen = true;
        if (entity instanceof Player player) markPlayerTicked(player);
    }

    public static void beginServerTick(MinecraftServer server) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.beginServerTick")) return;
        if (server == null) return;
        // Integrated servers can stop and restart inside one client JVM. Never carry
        // a previous world's attunement or tick markers into a different server instance.
        if (activeServer != server) {
            WATCHED.clear();
            LAST_TICKED.clear();
            LAST_GOOD_HEALTH.clear();
            SESSION_ATTUNED.clear();
            PRINCESS_TERMINATION_COMMITTED.clear();
            RESTORE_WARNED.clear();
            serverTickSerial = 0L;
            serverEntityTickBridgeSeen = false;
            NamelessPrincessDomain.clearAegisWearerCache();
            activeServer = server;
        }
        serverTickSerial++;
        // If an external transfer threw before its RETURN injection, never let its
        // temporary authorization leak into a later server tick.
        DIMENSION_TRANSFERS.remove();
        PLAYER_LIST_LIFECYCLE.remove();
    }

    /** Called from MinecraftServer.tickServer TAIL; no Forge event subscription is required. */
    public static void endServerTick(MinecraftServer server) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.endServerTick")) return;
        if (server == null) return;
        UECS.observeTaskState("nameless-aegis-watchdog", NamelessAegisProtection.class.getName(), true, serverTickSerial);
        try {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                UUID id = player.getUUID();
                boolean wearingAegis = isCurrentlyWearing(player);
                if (wearingAegis) SESSION_ATTUNED.add(id);
                if (serverTickSerial % 20L == 0L && (wearingAegis || SESSION_ATTUNED.contains(id))) {
                    UECS.observeAegisState(id, player.level().dimension().location().toString(),
                            wearingAegis, SESSION_ATTUNED.contains(id), serverTickSerial);
                }
                if (!SESSION_ATTUNED.contains(id)) continue;
                WATCHED.put(id, player);
                maintain(player);
                recoverPlayerRegistration(server, player);
                recoverSkippedTick(player);
                if (serverTickSerial % 20L == 0L) {
                    UECS.verifyAegisState(player, wearingAegis, SESSION_ATTUNED.contains(id),
                            server.getPlayerList().getPlayer(id) == player, serverTickSerial);
                }
            }

            // Remove ended sessions only after checking the authoritative PlayerList.
            WATCHED.entrySet().removeIf(entry -> {
                ServerPlayer current = server.getPlayerList().getPlayer(entry.getKey());
                if (current != entry.getValue() && current == null) {
                    SESSION_ATTUNED.remove(entry.getKey());
                    PRINCESS_TERMINATION_COMMITTED.remove(entry.getKey());
                    UECS.removeAegisState(entry.getKey(), serverTickSerial);
                    LAST_TICKED.remove(entry.getKey());
                    LAST_GOOD_HEALTH.remove(entry.getKey());
                    RESTORE_WARNED.remove(entry.getKey());
                    return true;
                }
                if (current != null && current != entry.getValue()) {
                    WATCHED.put(entry.getKey(), current);
                    return false;
                }
                return false;
            });
        } catch (Throwable failure) {
            LOGGER.error("Nameless Aegis server watchdog encountered an error", failure);
        }
    }

    private static void maintain(ServerPlayer player) {
        if (player == null || player.level().isClientSide
                || PRINCESS_TERMINATION_COMMITTED.contains(player.getUUID())) return;
        UUID playerId = player.getUUID();
        float currentHealth = player.getHealth();
        Float previousHealth = LAST_GOOD_HEALTH.get(playerId);
        if (previousHealth == null || !Float.isFinite(previousHealth)) {
            previousHealth = Float.isFinite(currentHealth) ? currentHealth : Math.max(1.0F, player.getMaxHealth());
            LAST_GOOD_HEALTH.put(playerId, previousHealth);
        }
        if (!Float.isFinite(currentHealth) || currentHealth + 1.0E-4F < previousHealth) {
            player.setHealth(Math.max(1.0F, previousHealth));
            currentHealth = player.getHealth();
        }
        if (Float.isFinite(currentHealth) && currentHealth > previousHealth) {
            LAST_GOOD_HEALTH.put(playerId, currentHealth);
        }
        // Attunement remains authoritative for this session even if another system
        // changes the chest slot after the initial equip. Restore death/removed flags
        // for every attuned wearer, not only while the item is still visible in-slot.
        if (DivineAegisService.isActive(player)) {
            player.setInvulnerable(true);
            player.getAbilities().invulnerable = true;
            player.getAbilities().mayfly = true;
            player.getAbilities().setFlyingSpeed(0.10F);
            if (player.getHealth() <= 0.0F || !Float.isFinite(player.getHealth())) {
                player.setHealth(Math.max(1.0F, previousHealth));
            }
            if (player.isDeadOrDying() || rawIsRemoved(player)) {
                player.revive();
                player.setHealth(Math.max(1.0F, previousHealth));
            }
        } else {
            if (player.getHealth() <= 0.0F || !Float.isFinite(player.getHealth())) {
                player.setHealth(Math.max(1.0F, previousHealth));
            }
            if (player.isDeadOrDying() || rawIsRemoved(player)) {
                player.revive();
                if (player.getHealth() <= 0.0F || !Float.isFinite(player.getHealth())) {
                    player.setHealth(Math.max(1.0F, previousHealth));
                }
            }
        }
        if (player.getTicksFrozen() > 0) player.setTicksFrozen(0);
        if (player.getPose() == Pose.DYING) player.setPose(Pose.STANDING);
        if (player.isOnFire()) player.clearFire();
        for (MobEffectInstance effect : new ArrayList<>(player.getActiveEffects())) {
            if (effect.getEffect().getCategory() == MobEffectCategory.HARMFUL) {
                player.removeEffect(effect.getEffect());
            }
        }
    }

    private static void recoverPlayerRegistration(MinecraftServer server, ServerPlayer player) {
        if (player == null || PRINCESS_TERMINATION_COMMITTED.contains(player.getUUID())
                || server == null || server.getPlayerList().getPlayer(player.getUUID()) != player
                || SovereignPlayerActorService.isDetached(player)
                || !(player.level() instanceof ServerLevel level)) return;
        boolean registered = level.getEntity(player.getId()) == player;
        if (registered && !rawIsRemoved(player)) {
            RESTORE_WARNED.remove(player.getUUID());
            return;
        }
        // Never call ServerLevel.addNewPlayer on an already-connected ServerPlayer.
        // That login-only funnel can collide with existing UUID/section manager entries
        // and corrupt DistanceManager player tickets. Request the proper world re-entry
        // path instead (full integrated-world rebuild locally, bounded fallback remotely).
        if (SovereignWorldReentryService.requestPlayer(server, player, "aegis-entity-index-mismatch")) {
            if (RESTORE_WARNED.add(player.getUUID())) {
                LOGGER.warn("[SOVEREIGN_WORLD_REENTRY] player index mismatch queued for world rebuild/re-entry: uuid={} dimension={}",
                        player.getUUID(), level.dimension().location());
            }
        }
    }

    /** Rebinds UUID-scoped Aegis state after PlayerList replaces the ServerPlayer object. */
    public static void onSoftReentry(ServerPlayer player) {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.onSoftReentry")) return;
        if (player == null || PRINCESS_TERMINATION_COMMITTED.contains(player.getUUID())
                || !isSessionProtected(player)) return;
        UUID id = player.getUUID();
        WATCHED.put(id, player);
        LAST_TICKED.remove(id);
        RESTORE_WARNED.remove(id);
        float health = player.getHealth();
        if (Float.isFinite(health) && health > 0.0F) LAST_GOOD_HEALTH.put(id, health);
        maintain(player);
    }

    private static void recoverSkippedTick(ServerPlayer player) {
        if (player == null || PRINCESS_TERMINATION_COMMITTED.contains(player.getUUID())
                || SovereignPlayerActorService.isDetached(player)
                || !(player.level() instanceof ServerLevel level)) return;
        // Never double-tick players when the Redirect hook itself failed to apply.
        // Once the bridge has been observed, a missing per-player mark is evidence
        // that a ticking chunk's entity path was skipped (e.g. a cancelled level tick).
        if (!serverEntityTickBridgeSeen) return;
        if (rawIsRemoved(player) || level.getEntity(player.getId()) != player) return;
        boolean ticking;
        try { ticking = level.getChunkSource().isPositionTicking(player.chunkPosition().toLong()); }
        catch (Throwable ignored) { return; }
        if (!ticking || LAST_TICKED.getOrDefault(player.getUUID(), Long.MIN_VALUE) == serverTickSerial) return;
        LAST_TICKED.put(player.getUUID(), serverTickSerial);
        try {
            // Only recover a missed tick in an actively ticking chunk; never advance
            // players in dormant/unloaded chunks or after a legitimate logout.
            player.tick();
        } catch (Throwable failure) {
            warnRestore(player, "protected player tick recovery failed: " + failure);
        }
    }

    private static void warnRestore(Entity entity, String detail) {
        if (entity != null && RESTORE_WARNED.add(entity.getUUID())) {
            LOGGER.error("Nameless Aegis could not fully restore player {} ({}): {}",
                    entity.getUUID(), entity.getType(), detail);
        }
    }

    public static void clearServerState() {
        if (alicemod$blockedForeignAegisMutation("NamelessAegisProtection.clearServerState")) return;
        WATCHED.clear();
        LAST_TICKED.clear();
        LAST_GOOD_HEALTH.clear();
        for (UUID playerId : SESSION_ATTUNED) UECS.removeAegisState(playerId, serverTickSerial);
        SESSION_ATTUNED.clear();
        PRINCESS_TERMINATION_COMMITTED.clear();
        RESTORE_WARNED.clear();
        serverTickSerial = 0L;
        activeServer = null;
        serverEntityTickBridgeSeen = false;
        NamelessPrincessDomain.clearAegisWearerCache();
        DIMENSION_TRANSFERS.remove();
        PLAYER_LIST_LIFECYCLE.remove();
    }
}
