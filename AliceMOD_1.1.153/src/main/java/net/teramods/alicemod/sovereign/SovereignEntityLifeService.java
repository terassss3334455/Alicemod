package net.teramods.alicemod.sovereign;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.mixin.LivingEntityHealthAccessor;
import net.teramods.alicemod.uecs.persistence.UecsJournalSavedData;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-authoritative common life ledger for loaded entities that have not entered a
 * subsystem-specific independent life domain (for example, the Trial Blade).
 *
 * LivingEntity HP is stored in Forge persistent entity data and is the value returned by
 * LivingEntity#getHealth on the server. The synchronized DATA_HEALTH_ID entry is maintained
 * only as an engine/client mirror. Death and erasure are logical states in this ledger; the
 * public Entity removal API is the final world-storage boundary and is verified by UUID lookup.
 *
 * This deliberately does not mutate private entity-manager collections or third-party fields.
 * An entity class that overrides getHealth/setHealth/isAlive without calling the base methods
 * must provide an explicit public adapter; no base-class Mixin can override such a subclass.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignEntityLifeService {
    private static final String ROOT = "alicemod_sovereign_life";
    private static final String INITIALIZED = "initialized";
    private static final String HP = "hp";
    private static final String MAX_HP = "max_hp";
    private static final String PRE_DEATH_HP = "pre_death_hp";
    private static final String STATE = "state";
    private static final String REASON = "reason";
    private static final String OWNER = "owner";
    private static final String DUE = "due";
    private static final String DIMENSION = "dimension";
    private static final String X = "x";
    private static final String Y = "y";
    private static final String Z = "z";

    private static final int MAX_PENDING_REMOVALS = 65536;
    private static final int MAX_REMOVALS_PER_TICK = 128;
    private static final int MAX_REMOVE_ATTEMPTS = 5;

    public enum LifeState {
        ALIVE,
        DEATH_PENDING,
        DEAD,
        ERASURE_PENDING,
        ERASED,
        PLAYER_LOGICAL_DEATH,
        REMOVAL_UNCONFIRMED
    }

    private static final Map<UUID, PendingRemoval> PENDING = new LinkedHashMap<>();

    private SovereignEntityLifeService() { }

    private static final class PendingRemoval {
        final UUID uuid;
        String dimension;
        BlockPos position;
        WeakReference<Entity> instance;
        RemovalReason reason;
        long dueTick;
        int attempts;

        PendingRemoval(Entity entity, RemovalReason reason, long dueTick) {
            this.uuid = entity.getUUID();
            this.dimension = entity.level().dimension().location().toString();
            this.position = entity.blockPosition();
            this.instance = new WeakReference<>(entity);
            this.reason = reason;
            this.dueTick = dueTick;
        }
    }

    /** Null means that this entity is not currently governed by the server-side ledger. */
    public static Float readHealthOverride(LivingEntity entity) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity)) return null;
        CompoundTag tag = readRoot(entity);
        if (tag == null || !tag.getBoolean(INITIALIZED)) return null;
        LifeState state = readState(tag);
        if (entity instanceof Player && state == LifeState.PLAYER_LOGICAL_DEATH) {
            return readRawHealth(entity);
        }
        if (isTerminalHealthState(state)) return 0.0F;
        float max = tag.contains(MAX_HP) && Float.isFinite(tag.getFloat(MAX_HP)) && tag.getFloat(MAX_HP) > 0.0F
                ? tag.getFloat(MAX_HP) : safeMaxHealth(entity);
        float stored = tag.contains(HP) ? tag.getFloat(HP) : readRawHealth(entity);
        if (!Float.isFinite(stored)) stored = 0.0F;
        stored = clamp(stored, max);
        if (!tag.contains(HP) || Math.abs(stored - tag.getFloat(HP)) > 1.0E-4F) tag.putFloat(HP, stored);
        if (!tag.contains(MAX_HP) || Math.abs(max - tag.getFloat(MAX_HP)) > 1.0E-4F) tag.putFloat(MAX_HP, max);
        return stored;
    }

    /** Returns the ledger-owned maximum HP once the entity has entered a server level. */
    public static Float readMaxHealthOverride(LivingEntity entity) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity)) return null;
        CompoundTag tag = readRoot(entity);
        if (tag == null || !tag.getBoolean(INITIALIZED) || !tag.contains(MAX_HP)) return null;
        float value = tag.getFloat(MAX_HP);
        return Float.isFinite(value) && value > 0.0F ? value : 20.0F;
    }

    /**
     * AliceMOD-owned API for effects/items that intentionally change the entity's maximum HP.
     * The vanilla MAX_HEALTH attribute is used only once to seed an entity's initial value.
     */
    public static boolean setMaxHealth(LivingEntity entity, float requestedMaxHealth) {
        if (SovereignBladeTrialService.isManagedBySword(entity)) return true;
        if (!isServerThread(entity) || !Float.isFinite(requestedMaxHealth) || requestedMaxHealth <= 0.0F) return false;
        CompoundTag tag = ensure(entity);
        if (tag == null) return false;
        float max = Math.max(1.0F, requestedMaxHealth);
        tag.putFloat(MAX_HP, max);
        LifeState state = readState(tag);
        if (entity instanceof Player && state == LifeState.PLAYER_LOGICAL_DEATH) {
            // Trial-blade logical player death deliberately preserves the real player HP,
            // connection and active player-list entry until the game's own respawn lifecycle.
            syncEngineMirror(entity, readRawHealth(entity));
            return true;
        }
        if (state == LifeState.ERASURE_PENDING || state == LifeState.ERASED
                || state == LifeState.DEAD || state == LifeState.REMOVAL_UNCONFIRMED) return true;
        float current = currentStoredHealth(entity, tag);
        float clamped = Math.min(max, Math.max(0.0F, current));
        tag.putFloat(HP, clamped);
        if (clamped <= 0.0F) {
            tag.putString(STATE, LifeState.DEATH_PENDING.name());
            tag.putString(REASON, "custom-maximum-health-clamped-current-to-zero");
            storeLocation(entity, tag);
            persistRegistryState(entity, SovereignEntityStateRegistry.Status.DEATH_PENDING,
                    "common-maximum-health-reduced-to-zero");
            if (!(entity instanceof Player)) scheduleRemoval(entity, RemovalReason.KILLED, gameTime(entity) + 20L);
        }
        syncEngineMirror(entity, clamped);
        return true;
    }

    /**
     * Handles the server-side setHealth call. Returning true means the custom ledger handled
     * the write and the vanilla setter must not become a second source of truth.
     */
    public static boolean writeHealthOverride(LivingEntity entity, float requestedHealth) {
        if (SovereignBladeTrialService.isManagedBySword(entity)) return true;
        if (!isServerThread(entity)) return false;
        CompoundTag tag = readRoot(entity);
        if (tag == null || !tag.getBoolean(INITIALIZED)) return false;

        if (entity instanceof Player player) {
            if (NamelessAegisProtection.shouldBlockHealthDecrease(player, requestedHealth)) {
                syncEngineMirror(entity, currentStoredHealth(entity, tag));
                return true;
            }
        }

        LifeState state = readState(tag);
        if (state == LifeState.ERASURE_PENDING || state == LifeState.ERASED
                || state == LifeState.DEAD || state == LifeState.REMOVAL_UNCONFIRMED) {
            syncEngineMirror(entity, 0.0F);
            return true;
        }

        float max = tag.contains(MAX_HP) && Float.isFinite(tag.getFloat(MAX_HP)) && tag.getFloat(MAX_HP) > 0.0F
                ? tag.getFloat(MAX_HP) : safeMaxHealth(entity);
        float value = clamp(requestedHealth, max);
        if (entity instanceof Player player && NamelessAegisProtection.isDeathProtected(player)
                && value <= 0.0F) {
            value = Math.max(1.0F, Math.min(max, currentStoredHealth(entity, tag)));
        }

        tag.putFloat(HP, value);
        tag.putFloat(MAX_HP, max);
        tag.putBoolean(INITIALIZED, true);
        if (value <= 0.0F) {
            tag.putString(STATE, LifeState.DEATH_PENDING.name());
            tag.putString(REASON, "server-set-health-zero");
            storeLocation(entity, tag);
            persistRegistryState(entity, SovereignEntityStateRegistry.Status.DEATH_PENDING, "common-health-zero");
            if (!(entity instanceof Player)) scheduleRemoval(entity, RemovalReason.KILLED, gameTime(entity) + 20L);
        } else {
            // A normal resurrection/heal can reverse a death that has not yet crossed the
            // actual removal boundary. Explicit erasure and confirmed death remain terminal.
            if (state == LifeState.DEATH_PENDING) cancelPending(entity.getUUID());
            tag.putString(STATE, LifeState.ALIVE.name());
            tag.remove(REASON);
            tag.remove(PRE_DEATH_HP);
            persistRegistryState(entity, SovereignEntityStateRegistry.Status.ALIVE, "common-health-restored");
        }
        syncEngineMirror(entity, value);
        return true;
    }

    /** Common alive predicate used by Entity and LivingEntity base-class Mixins. */
    public static Boolean readAliveOverride(Entity entity) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity)) return null;
        CompoundTag tag = readRoot(entity);
        if (tag == null || !tag.getBoolean(INITIALIZED)) return null;
        LifeState state = readState(tag);
        if (entity.isRemoved()) return false;
        if (entity instanceof Player player && NamelessAegisProtection.isDeathProtected(player)) return true;
        if (entity instanceof Player && state == LifeState.PLAYER_LOGICAL_DEATH) return true;
        if (isTerminalHealthState(state)) return false;
        if (entity instanceof LivingEntity living) {
            Float health = readHealthOverride(living);
            if (health == null) return null;
            return health > 0.0F;
        }
        return true;
    }

    /** Common death predicate; a player logical erasure remains non-terminal to the connection. */
    public static Boolean readDeadOrDyingOverride(LivingEntity entity) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity)) return null;
        CompoundTag tag = readRoot(entity);
        if (tag == null || !tag.getBoolean(INITIALIZED)) return null;
        LifeState state = readState(tag);
        if (entity instanceof Player player && (state == LifeState.PLAYER_LOGICAL_DEATH
                || NamelessAegisProtection.isDeathProtected(player))) return false;
        if (isTerminalHealthState(state)) return true;
        return currentStoredHealth(entity, tag) <= 0.0F;
    }

    /** Records a natural death while leaving vanilla loot/event presentation as a compatibility layer. */
    public static void onDie(LivingEntity entity, DamageSource source) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity)) return;
        if (entity instanceof Player player && NamelessAegisProtection.isDeathProtected(player)) return;
        if (NamelessAegisProtection.isDeathProtected(entity)) return;
        CompoundTag tag = ensure(entity);
        if (tag == null) return;
        LifeState state = readState(tag);
        if (state == LifeState.ERASURE_PENDING || state == LifeState.ERASED
                || state == LifeState.REMOVAL_UNCONFIRMED || state == LifeState.DEATH_PENDING
                || state == LifeState.DEAD || state == LifeState.PLAYER_LOGICAL_DEATH) return;

        tag.putFloat(PRE_DEATH_HP, currentStoredHealth(entity, tag));
        tag.putFloat(HP, 0.0F);
        tag.putString(STATE, LifeState.DEATH_PENDING.name());
        tag.putString(REASON, "living-entity-die:" + safeDamageKey(source));
        storeLocation(entity, tag);
        syncEngineMirror(entity, 0.0F);
        persistRegistryState(entity, SovereignEntityStateRegistry.Status.DEATH_PENDING, "common-die-hook");
        if (!(entity instanceof Player)) scheduleRemoval(entity, RemovalReason.KILLED, gameTime(entity) + 20L);
    }

    /**
     * A canceled LivingDeathEvent may intentionally protect a real player. Restore that
     * player's pre-death ledger value instead of leaving a connected player stuck at 0 HP.
     * Non-player death cancellations are intentionally ignored; their common removal request
     * remains authoritative and is retried through the public lifecycle API.
     */
    public static void restoreCancelledPlayerDeath(LivingEntity entity) {
        if (!(entity instanceof Player) || !isServerThread(entity)) return;
        CompoundTag tag = readRoot(entity);
        if (tag == null || !tag.getBoolean(INITIALIZED) || readState(tag) != LifeState.DEATH_PENDING) return;
        float max = tag.contains(MAX_HP) && Float.isFinite(tag.getFloat(MAX_HP)) && tag.getFloat(MAX_HP) > 0.0F
                ? tag.getFloat(MAX_HP) : safeMaxHealth(entity);
        float previous = tag.contains(PRE_DEATH_HP) ? tag.getFloat(PRE_DEATH_HP) : max;
        if (!Float.isFinite(previous) || previous <= 0.0F) previous = max;
        previous = clamp(previous, max);
        tag.putFloat(HP, previous);
        tag.putString(STATE, LifeState.ALIVE.name());
        tag.remove(REASON);
        tag.remove(PRE_DEATH_HP);
        cancelPending(entity.getUUID());
        persistRegistryState(entity, SovereignEntityStateRegistry.Status.ALIVE,
                "player-death-event-cancelled-and-common-life-restored");
        syncEngineMirror(entity, previous);
    }

    /**
     * Other AliceMOD terminal abilities may use this common life ledger. The Trial Blade is
     * explicitly excluded and owns its own SavedData/runtime tombstone. Players receive only a
     * logical record: their real HP, player-list entry and connection are retained here.
     */
    public static void beginErasure(Entity entity, UUID owner, long now, int animationTicks) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity)) return;
        CompoundTag tag = ensure(entity);
        if (tag == null) return;
        if (entity instanceof Player) {
            tag.putString(STATE, LifeState.PLAYER_LOGICAL_DEATH.name());
            tag.putString(REASON, "sovereign-trial-blade-player-logical-death");
            storeLocation(entity, tag);
            if (owner != null) tag.putUUID(OWNER, owner);
            tag.putLong(DUE, now + Math.max(0, animationTicks));
            return;
        }
        LifeState state = readState(tag);
        if (state == LifeState.ERASED || state == LifeState.DEAD) return;
        tag.putFloat(HP, 0.0F);
        tag.putString(STATE, LifeState.ERASURE_PENDING.name());
        tag.putString(REASON, "sovereign-trial-blade-erasure");
        storeLocation(entity, tag);
        if (owner != null) tag.putUUID(OWNER, owner);
        persistRegistryState(entity, SovereignEntityStateRegistry.Status.ERASURE_PENDING,
                "sovereign-trial-blade-erasure-started");
        long due = now + Math.max(0, animationTicks);
        tag.putLong(DUE, due);
        if (entity instanceof LivingEntity living) syncEngineMirror(living, 0.0F);
        // The common life authority owns the final removal deadline; the sword-specific
        // presentation service may also verify it, but is no longer the sole deletion path.
        scheduleRemoval(entity, RemovalReason.DISCARDED, due);
    }

    /** Called from the base Entity.remove hook for ordinary public removal requests. */
    public static void onRemovalRequested(Entity entity, RemovalReason reason) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity) || reason == null) return;
        if (reason != RemovalReason.KILLED && reason != RemovalReason.DISCARDED) return;
        if (entity instanceof Player) {
            if (reason == RemovalReason.KILLED) {
                CompoundTag playerTag = ensure(entity);
                if (playerTag != null && !NamelessAegisProtection.isDeathProtected(entity)) {
                    playerTag.putString(STATE, LifeState.DEATH_PENDING.name());
                    playerTag.putString(REASON, "player-killed-removal-request");
                }
            }
            return;
        }
        CompoundTag tag = ensure(entity);
        if (tag == null) return;
        storeLocation(entity, tag);
        LifeState current = readState(tag);
        if (current != LifeState.ERASURE_PENDING && current != LifeState.DEATH_PENDING
                && current != LifeState.ERASED && current != LifeState.DEAD) {
            if (reason == RemovalReason.KILLED) {
                if (entity instanceof LivingEntity living) {
                    tag.putFloat(HP, 0.0F);
                    syncEngineMirror(living, 0.0F);
                }
                tag.putString(STATE, LifeState.DEATH_PENDING.name());
                tag.putString(REASON, "public-killed-removal-request");
            } else {
                tag.putString(STATE, LifeState.ERASURE_PENDING.name());
                tag.putString(REASON, "public-discard-removal-request");
            }
        }
        persistRegistryState(entity, reason == RemovalReason.KILLED
                ? SovereignEntityStateRegistry.Status.DEATH_PENDING
                : SovereignEntityStateRegistry.Status.ERASURE_PENDING,
                reason == RemovalReason.KILLED ? "public-remove-killed" : "public-remove-discarded");
        scheduleRemoval(entity, reason, gameTime(entity) + 1L);
    }

    /** Starts a custom removal request immediately, preserving the caller's chosen public reason. */
    public static void requestRemovalNow(Entity entity, boolean erased) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity) || entity instanceof Player) return;
        RemovalReason reason = erased ? RemovalReason.DISCARDED : RemovalReason.KILLED;
        try {
            entity.remove(reason);
            if (!entity.isRemoved()) entity.discard();
        } catch (RuntimeException | LinkageError ignored) { }
    }

    public static LifeState getState(Entity entity) {
        if (entity == null || SovereignBladeTrialService.isManagedBySword(entity)) return null;
        CompoundTag tag = readRoot(entity);
        return tag == null ? null : readState(tag);
    }

    /** Initializes every server-side Entity as it enters a loaded level. */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event == null || event.isCanceled() || event.getEntity() == null
                || !(event.getLevel() instanceof ServerLevel level)
                || level.getServer() == null || !level.getServer().isSameThread()) return;
        Entity entity = event.getEntity();
        if (SovereignBladeTrialService.isManagedBySword(entity)) return;
        CompoundTag tag = ensure(entity);
        if (tag == null) return;
        storeLocation(entity, tag);
        LifeState state = readState(tag);
        if (!(entity instanceof Player)) {
            String persisted = null;
            try {
                UecsJournalSavedData journal = UecsJournalSavedData.get(level.getServer());
                if (journal != null) persisted = journal.latestEntityState(entity.getUUID());
            } catch (RuntimeException | LinkageError ignored) { }
            if (persisted != null) {
                String[] fields = persisted.split("\\|", 4);
                if (fields.length >= 2 && ("DEAD".equals(fields[1]) || "DEATH_PENDING".equals(fields[1]))) {
                    state = "DEAD".equals(fields[1]) ? LifeState.DEAD : LifeState.DEATH_PENDING;
                    tag.putString(STATE, state.name());
                    tag.putFloat(HP, 0.0F);
                    tag.putString(REASON, "persisted-common-life-death-state");
                } else if (fields.length >= 2 && ("ERASED".equals(fields[1]) || "ERASURE_PENDING".equals(fields[1]))) {
                    state = "ERASED".equals(fields[1]) ? LifeState.ERASED : LifeState.ERASURE_PENDING;
                    tag.putString(STATE, state.name());
                    tag.putFloat(HP, 0.0F);
                    tag.putString(REASON, "persisted-common-life-erasure-state");
                }
            }
        }
        if (entity instanceof Player && state == LifeState.PLAYER_LOGICAL_DEATH) return;
        if (entity instanceof LivingEntity living && state == LifeState.ALIVE
                && currentStoredHealth(living, tag) <= 0.0F) {
            tag.putString(STATE, LifeState.DEATH_PENDING.name());
            tag.putString(REASON, "loaded-with-zero-authoritative-health");
            state = LifeState.DEATH_PENDING;
        }
        if (state == LifeState.DEATH_PENDING || state == LifeState.ERASURE_PENDING) {
            if (entity instanceof LivingEntity living && !(entity instanceof Player)) syncEngineMirror(living, 0.0F);
            RemovalReason reason = state == LifeState.DEATH_PENDING ? RemovalReason.KILLED : RemovalReason.DISCARDED;
            long due = Math.max(level.getServer().overworld().getGameTime() + 1L,
                    tag.contains(DUE) ? tag.getLong(DUE) : 0L);
            scheduleRemoval(entity, reason, due);
        } else if (state == LifeState.DEAD || state == LifeState.ERASED
                || state == LifeState.REMOVAL_UNCONFIRMED) {
            if (entity instanceof LivingEntity living && !(entity instanceof Player)) syncEngineMirror(living, 0.0F);
            scheduleRemoval(entity, state == LifeState.DEAD ? RemovalReason.KILLED : RemovalReason.DISCARDED,
                    level.getServer().overworld().getGameTime() + 1L);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event == null || event.getEntity() == null) return;
        Entity entity = event.getEntity();
        if (SovereignBladeTrialService.isManagedBySword(entity)) return;
        if (!(entity.level() instanceof ServerLevel level) || level.getServer() == null
                || !level.getServer().isSameThread()) return;
        RemovalReason reason = entity.getRemovalReason();
        if (reason == RemovalReason.KILLED || reason == RemovalReason.DISCARDED) {
            CompoundTag tag = ensure(entity);
            if (tag != null && !(entity instanceof Player)) {
                tag.putString(STATE, reason == RemovalReason.KILLED
                        ? LifeState.DEAD.name() : LifeState.ERASED.name());
                tag.putLong(DUE, 0L);
            }
        }
        // UNLOADED_TO_CHUNK and CHANGED_DIMENSION are intentionally not death/erasure.
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer() == null) return;
        tickPendingRemovals(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        synchronized (PENDING) { PENDING.clear(); }
    }

    /** A real player respawn starts a fresh player life without removing the connection/list entry. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event == null || !(event.getEntity().level() instanceof ServerLevel)) return;
        Player player = event.getEntity();
        CompoundTag tag = ensure(player);
        if (tag == null) return;
        float raw = readRawHealth(player);
        float max = safeMaxHealth(player);
        tag.putBoolean(INITIALIZED, true);
        tag.putFloat(MAX_HP, max);
        tag.putFloat(HP, clamp(raw > 0.0F ? raw : max, max));
        tag.putString(STATE, LifeState.ALIVE.name());
        tag.remove(REASON);
        tag.remove(PRE_DEATH_HP);
        cancelPending(player.getUUID());
        persistRegistryState(player, SovereignEntityStateRegistry.Status.ALIVE, "player-respawned-common-life-reset");
        syncEngineMirror(player, tag.getFloat(HP));
    }

    private static CompoundTag ensure(Entity entity) {
        if (SovereignBladeTrialService.isManagedBySword(entity) || !isServerThread(entity)) return null;
        CompoundTag tag = readRoot(entity);
        if (tag == null) {
            tag = new CompoundTag();
            entity.getPersistentData().put(ROOT, tag);
        }
        if (!tag.getBoolean(INITIALIZED)) {
            tag.putBoolean(INITIALIZED, true);
            tag.putString(STATE, LifeState.ALIVE.name());
            storeLocation(entity, tag);
            if (entity instanceof LivingEntity living) {
                float max = safeMaxHealth(living);
                float raw = readRawHealth(living);
                tag.putFloat(MAX_HP, max);
                tag.putFloat(HP, clamp(raw, max));
            }
        } else if (entity instanceof LivingEntity living) {
            // Do not re-read the vanilla attribute after initialization. MAX_HP is owned by
            // this ledger; external mods must use setMaxHealth() to change the authority value.
            float max = tag.contains(MAX_HP) && Float.isFinite(tag.getFloat(MAX_HP)) && tag.getFloat(MAX_HP) > 0.0F
                    ? tag.getFloat(MAX_HP) : safeMaxHealth(living);
            if (!tag.contains(MAX_HP) || !Float.isFinite(tag.getFloat(MAX_HP)) || tag.getFloat(MAX_HP) <= 0.0F) {
                tag.putFloat(MAX_HP, max);
            }
            if (!tag.contains(HP)) tag.putFloat(HP, clamp(readRawHealth(living), max));
        }
        return tag;
    }

    private static void storeLocation(Entity entity, CompoundTag tag) {
        if (entity == null || tag == null) return;
        tag.putString(DIMENSION, entity.level().dimension().location().toString());
        tag.putInt(X, entity.blockPosition().getX());
        tag.putInt(Y, entity.blockPosition().getY());
        tag.putInt(Z, entity.blockPosition().getZ());
    }

    private static CompoundTag readRoot(Entity entity) {
        if (entity == null) return null;
        try {
            CompoundTag persistent = entity.getPersistentData();
            return persistent.contains(ROOT, 10) ? persistent.getCompound(ROOT) : null;
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static LifeState readState(CompoundTag tag) {
        try { return LifeState.valueOf(tag.getString(STATE)); }
        catch (IllegalArgumentException ignored) { return LifeState.ALIVE; }
    }

    private static boolean isTerminalHealthState(LifeState state) {
        return state == LifeState.DEATH_PENDING || state == LifeState.DEAD
                || state == LifeState.ERASURE_PENDING || state == LifeState.ERASED
                || state == LifeState.REMOVAL_UNCONFIRMED;
    }

    private static boolean isServerThread(Entity entity) {
        if (entity == null || entity.level().isClientSide || !(entity.level() instanceof ServerLevel level)) return false;
        MinecraftServer server = level.getServer();
        return server != null && server.isSameThread();
    }

    private static long gameTime(Entity entity) {
        return entity.level() instanceof ServerLevel level && level.getServer() != null
                ? level.getServer().overworld().getGameTime() : 0L;
    }

    /** Reads the synchronized mirror directly, bypassing this class's getHealth Mixin hook. */
    private static float readRawHealth(LivingEntity entity) {
        try {
            return entity.getEntityData().get(LivingEntityHealthAccessor.alicemod$getHealthDataAccessor());
        } catch (RuntimeException | LinkageError ignored) {
            // Synched data may not be defined yet during early entity construction.
            return 20.0F;
        }
    }

    private static float safeMaxHealth(LivingEntity entity) {
        try {
            float value = entity.getMaxHealth();
            return Float.isFinite(value) && value > 0.0F ? value : 20.0F;
        } catch (RuntimeException | LinkageError ignored) {
            return 20.0F;
        }
    }

    private static float clamp(float value, float max) {
        if (!Float.isFinite(value)) return 0.0F;
        return Math.max(0.0F, Math.min(Math.max(1.0F, max), value));
    }

    private static float currentStoredHealth(LivingEntity entity, CompoundTag tag) {
        if (entity instanceof Player && readState(tag) == LifeState.PLAYER_LOGICAL_DEATH) return readRawHealth(entity);
        float value = tag.contains(HP) ? tag.getFloat(HP) : readRawHealth(entity);
        return Float.isFinite(value) ? Math.max(0.0F, value) : 0.0F;
    }

    private static void syncEngineMirror(LivingEntity entity, float value) {
        syncEngineMirror(entity, value, true);
    }

    private static void syncEngineMirror(LivingEntity entity, float value, boolean sync) {
        if (!sync || entity == null) return;
        float safe = Float.isFinite(value) ? Math.max(0.0F, Math.min(safeMaxHealth(entity), value)) : 0.0F;
        try {
            entity.getEntityData().set(LivingEntityHealthAccessor.alicemod$getHealthDataAccessor(), safe);
        } catch (RuntimeException | LinkageError ignored) {
            // Entity construction can call setHealth before its synchronized fields are defined.
        }
    }

    private static String safeDamageKey(DamageSource source) {
        if (source == null) return "unknown";
        try { return source.getMsgId().replace('|', '/').replace('\n', ' '); }
        catch (RuntimeException ignored) { return "unknown"; }
    }

    private static void scheduleRemoval(Entity entity, RemovalReason reason, long dueTick) {
        if (entity == null || reason == null || entity instanceof Player
                || SovereignBladeTrialService.isManagedBySword(entity)) return;
        synchronized (PENDING) {
            PendingRemoval existing = PENDING.get(entity.getUUID());
            if (existing != null) {
                existing.reason = reason;
                existing.dueTick = Math.min(existing.dueTick, dueTick);
                return;
            }
            if (PENDING.size() >= MAX_PENDING_REMOVALS) {
                CompoundTag tag = readRoot(entity);
                if (tag != null) {
                    tag.putString(STATE, LifeState.REMOVAL_UNCONFIRMED.name());
                    tag.putString(REASON, "common-removal-queue-capacity");
                }
                return;
            }
            PENDING.put(entity.getUUID(), new PendingRemoval(entity, reason, dueTick));
        }
    }

    private static void cancelPending(UUID uuid) {
        synchronized (PENDING) { PENDING.remove(uuid); }
    }

    private static void tickPendingRemovals(MinecraftServer server) {
        long now = server.overworld().getGameTime();
        List<PendingRemoval> due = new ArrayList<>();
        synchronized (PENDING) {
            for (PendingRemoval pending : PENDING.values()) {
                if (pending.dueTick <= now && due.size() < MAX_REMOVALS_PER_TICK) due.add(pending);
            }
        }
        for (PendingRemoval pending : due) {
            Entity remembered = pending.instance.get();
            if (remembered != null && SovereignBladeTrialService.isManagedBySword(remembered)) {
                cancelPending(pending.uuid);
                continue;
            }
            if (remembered != null && remembered.level() instanceof ServerLevel rememberedLevel
                    && rememberedLevel.getServer() == server) {
                String currentDimension = rememberedLevel.dimension().location().toString();
                if (!currentDimension.equals(pending.dimension)) {
                    // A genuine dimension transfer is not death. Follow the same UUID to its
                    // new loaded level and keep the already-committed terminal state.
                    pending.dimension = currentDimension;
                    pending.position = remembered.blockPosition();
                    pending.instance = new WeakReference<>(remembered);
                    pending.dueTick = now + 1L;
                    continue;
                }
            }

            ServerLevel level = findLevel(server, pending.dimension);
            if (level == null) {
                deferOrUnconfirm(pending, now, remembered, "dimension-not-loaded");
                continue;
            }
            Entity indexed = level.getEntity(pending.uuid);
            if (indexed != null && SovereignBladeTrialService.isManagedBySword(indexed)) {
                cancelPending(pending.uuid);
                continue;
            }
            if (indexed == null) {
                Entity moved = findEntityInLoadedDimensions(server, pending.uuid);
                if (moved != null && moved.level() instanceof ServerLevel movedLevel) {
                    pending.dimension = movedLevel.dimension().location().toString();
                    pending.position = moved.blockPosition();
                    pending.instance = new WeakReference<>(moved);
                    pending.dueTick = now + 1L;
                    continue;
                }
            }
            if (!level.hasChunkAt(pending.position)) {
                deferOrUnconfirm(pending, now, remembered, "chunk-not-loaded-no-force-load");
                continue;
            }
            Entity target = indexed != null ? indexed : remembered;
            if (target == null) {
                confirmRemoval(pending, level, null);
                continue;
            }
            if (target.level() instanceof ServerLevel targetLevel
                    && targetLevel.getServer() == server
                    && targetLevel.dimension().location().toString().equals(pending.dimension)) {
                try {
                    if (pending.reason == RemovalReason.KILLED) target.remove(RemovalReason.KILLED);
                    else target.remove(RemovalReason.DISCARDED);
                    if (!target.isRemoved()) target.discard();
                } catch (RuntimeException | LinkageError ignored) { }
            }
            Entity stillIndexed = level.getEntity(pending.uuid);
            if (stillIndexed == null) {
                // Recheck every loaded dimension before treating a missing lookup as proof.
                Entity elsewhere = findEntityInLoadedDimensions(server, pending.uuid);
                if (elsewhere != null) {
                    if (elsewhere.level() instanceof ServerLevel elsewhereLevel) {
                        pending.dimension = elsewhereLevel.dimension().location().toString();
                        pending.position = elsewhere.blockPosition();
                        pending.instance = new WeakReference<>(elsewhere);
                        pending.dueTick = now + 1L;
                    } else {
                        deferOrUnconfirm(pending, now, elsewhere, "uuid-present-outside-pending-level");
                    }
                } else {
                    confirmRemoval(pending, level, target);
                }
            } else {
                deferOrUnconfirm(pending, now, stillIndexed, "still-in-public-uuid-lookup");
            }
        }
    }

    private static void confirmRemoval(PendingRemoval pending, ServerLevel level, Entity target) {
        if (target != null) {
            CompoundTag tag = readRoot(target);
            if (tag != null) {
                tag.putString(STATE, pending.reason == RemovalReason.KILLED
                        ? LifeState.DEAD.name() : LifeState.ERASED.name());
                tag.putLong(DUE, 0L);
            }
        }
        cancelPending(pending.uuid);
    }

    private static void deferOrUnconfirm(PendingRemoval pending, long now, Entity target, String reason) {
        pending.attempts++;
        if (pending.attempts >= MAX_REMOVE_ATTEMPTS) {
            if (target != null) {
                CompoundTag tag = readRoot(target);
                if (tag != null) {
                    tag.putString(STATE, LifeState.REMOVAL_UNCONFIRMED.name());
                    tag.putString(REASON, reason);
                }
            }
            cancelPending(pending.uuid);
            return;
        }
        pending.dueTick = now + ("chunk-not-loaded-no-force-load".equals(reason) ? 20L : 1L);
    }

    private static void persistRegistryState(Entity entity, SovereignEntityStateRegistry.Status status, String reason) {
        if (entity == null || status == null || !(entity.level() instanceof ServerLevel level)
                || level.getServer() == null || !level.getServer().isSameThread()) return;
        try { SovereignEntityStateRegistry.mark(level, entity, status, reason, null); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    private static Entity findEntityInLoadedDimensions(MinecraftServer server, UUID uuid) {
        if (server == null || uuid == null) return null;
        for (ServerLevel level : server.getAllLevels()) {
            Entity found = level.getEntity(uuid);
            if (found != null) return found;
        }
        return null;
    }

    private static ServerLevel findLevel(MinecraftServer server, String dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().toString().equals(dimension)) return level;
        }
        return null;
    }

    public static String diagnostics() {
        synchronized (PENDING) {
            return "SovereignLife pendingRemoval=" + PENDING.size()
                    + " (server authoritative, per-entity persistent data)";
        }
    }
}
