package net.teramods.alicemod.sovereign.blade;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.item.SovereignBladeTrialSwordItem;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.mixin.SovereignEntityLevelCallbackAccessor;
import net.teramods.alicemod.uecs.UecsEntityIntegrity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

import java.util.concurrent.ConcurrentHashMap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;

/**
 * Server-authoritative attack selection/presentation service for the separately registered Trial Blade.
 * HP, logical death, terminal collision suppression and removal retries are owned by this blade's
 * SavedData/runtime authority. It never delegates target life state to the common life ledger.
 * No client target ID, damage number or private mod manager is trusted.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignBladeTrialService {
    public static final double RANGE = 64.0D;
    public static final int MAX_TARGETS_PER_SWING = 32;
    public static final int ERASURE_ANIMATION_TICKS = 24;
    public static final int MAX_TARGET_UPDATES_PER_TICK = 64;
    public static final int MAX_WORLD_TARGETS_PER_ACTIVATION = 1024;
    private static final int ATTACK_RATE_LIMIT_TICKS = 3;
    private static final int MAX_WORLD_SWEEP_UPDATES_PER_TICK = 32;
    private static final int MAX_WORLD_SWEEP_IMPACTS_PER_TICK = 8;
    private static final Map<UUID, Long> LAST_ATTACK_TICK = new HashMap<>();
    private static final Map<UUID, UUID> BOSS_BAR_TARGET = new HashMap<>();
    /** UUID/type tombstones are kept for the lifetime of the server, even after public removal. */
    private static final Map<UUID, ManagedTarget> MANAGED_TARGETS = new ConcurrentHashMap<>();
    /** Exact runtime objects only while a sword-owned removal is pending. Cleared after confirmed detach. */
    private static final Map<UUID, Entity> LIVE_TARGETS = new ConcurrentHashMap<>();
    private static PendingWorldSweep pendingWorldSweep;
    private static long lastRemovalRetrySummaryTick = Long.MIN_VALUE;
    private static int pendingRemovalRetrySummaryCount;
    private static UUID pendingRemovalRetrySample;
    private static String pendingRemovalRetryDimension = "";
    /** Only this service may cross Entity#remove for a sword-owned tombstone. */
    private static final ThreadLocal<Integer> INTERNAL_REMOVAL_DEPTH = ThreadLocal.withInitial(() -> 0);

    private static final class ManagedTarget {
        final float maxHealth;
        volatile float health;
        volatile int status;

        ManagedTarget(SovereignBladeTrialSavedData.TargetRecord record) {
            this.maxHealth = (float)Math.max(1.0D, record.maxHp());
            this.health = (float)Math.max(0.0D, record.hp());
            this.status = record.status();
        }
    }

    private static final class PendingWorldSweep {
        final UUID owner;
        final UUID attackId;
        final List<Entity> targets;
        int cursor;
        int erased;
        Entity barTarget;

        PendingWorldSweep(UUID owner, UUID attackId, List<Entity> targets) {
            this.owner = owner;
            this.attackId = attackId;
            this.targets = targets;
        }
    }

    private SovereignBladeTrialService() {}

    /** Independent sword HP; null means this entity is outside the sword-owned life domain. */
    public static Float readIndependentHealth(LivingEntity entity) {
        ManagedTarget state = managedState(entity);
        return state == null ? null : state.health;
    }

    public static Float readIndependentMaxHealth(LivingEntity entity) {
        ManagedTarget state = managedState(entity);
        return state == null ? null : state.maxHealth;
    }

    /** Once terminal, external setHealth calls cannot write a second life source. */
    public static boolean writeIndependentHealth(LivingEntity entity, float requestedHealth) {
        ManagedTarget state = managedState(entity);
        if (state == null) return false;
        state.health = 0.0F;
        return true;
    }

    public static Boolean readIndependentAlive(Entity entity) {
        return managedState(entity) == null ? null : Boolean.FALSE;
    }

    public static Boolean readIndependentDeadOrDying(LivingEntity entity) {
        return managedState(entity) == null ? null : Boolean.TRUE;
    }

    public static boolean isManagedBySword(Entity entity) {
        return managedState(entity) != null;
    }

    public static boolean blocksExternalDamage(Entity entity) {
        return isManagedBySword(entity);
    }

    /** True when a foreign caller attempts to remove a sword-owned tombstone. */
    public static boolean blocksExternalRemoval(Entity entity) {
        return isManagedBySword(entity) && INTERNAL_REMOVAL_DEPTH.get() <= 0;
    }

    /** True only inside this sword's exact-object removal scope; used by lower-level manager guards. */
    public static boolean isInternalRemovalAuthorized(Entity entity) {
        return entity != null && !(entity instanceof Player)
                && INTERNAL_REMOVAL_DEPTH.get() > 0
                && MANAGED_TARGETS.containsKey(entity.getUUID());
    }

    /** The only permitted public removal path for a sword-owned entity. */
    public static void discardManaged(Entity entity) {
        if (entity == null) return;
        int previous = INTERNAL_REMOVAL_DEPTH.get();
        INTERNAL_REMOVAL_DEPTH.set(previous + 1);
        try {
            entity.discard();
        } finally {
            if (previous == 0) INTERNAL_REMOVAL_DEPTH.remove();
            else INTERNAL_REMOVAL_DEPTH.set(previous);
        }
    }

    private static ManagedTarget managedState(Entity entity) {
        if (entity == null || entity instanceof Player || !(entity.level() instanceof ServerLevel level)
                || level.getServer() == null) return null;
        // UUID is the sole persistent identity. Type, dimension and numeric entity ID are
        // metadata only: a replacement must not escape a tombstone by changing any of them.
        return MANAGED_TARGETS.get(entity.getUUID());
    }

    private static boolean isTerminalRecord(SovereignBladeTrialSavedData.TargetRecord record) {
        if (record == null) return false;
        return record.status() == SovereignBladeTrialSavedData.ERASING
                || record.status() == SovereignBladeTrialSavedData.REMOVAL_PENDING
                || record.status() == SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED
                || record.status() == SovereignBladeTrialSavedData.ERASED;
    }

    private static void bindManagedEntity(Entity entity, SovereignBladeTrialSavedData.TargetRecord record) {
        if (entity == null || entity instanceof Player || !isTerminalRecord(record)
                || !record.targetId().equals(entity.getUUID())) return;
        LIVE_TARGETS.put(entity.getUUID(), entity);
        ManagedTarget existing = MANAGED_TARGETS.get(entity.getUUID());
        if (existing != null) {
            existing.health = 0.0F;
            existing.status = record.status();
        } else {
            MANAGED_TARGETS.put(entity.getUUID(), new ManagedTarget(record));
        }
        // This is the sword's own terminal route, not a call into vanilla health/death.
        // noPhysics also closes block/entity collision while the exact object awaits removal.
        entity.noPhysics = true;
        entity.setInvulnerable(true);
        entity.setDeltaMovement(Vec3.ZERO);
        entity.hurtMarked = true;
        if (entity instanceof Mob mob) {
            mob.setNoAi(true);
            mob.setTarget(null);
        }
    }

    /**
     * Final ingress guard for both event-driven spawns and Forge's add-without-event chunk path.
     * A terminal UUID is rejected before PersistentEntitySectionManager stores any reference.
     */
    public static boolean rejectTerminalReentry(Entity entity) {
        if (entity == null || entity instanceof Player
                || !(entity.level() instanceof ServerLevel level)
                || level.getServer() == null || !level.getServer().isSameThread()) return false;
        SovereignBladeTrialSavedData data = SovereignBladeTrialSavedData.get(level.getServer());
        SovereignBladeTrialSavedData.TargetRecord record = data.get(entity.getUUID());
        if (!isTerminalRecord(record)) return false;
        bindManagedEntity(entity, record);
        record.refreshLocatedEntity(entity);
        if (record.status() == SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED) {
            record.beginRemovalVerification(level.getGameTime() + 1L);
        }
        try { discardManaged(entity); }
        catch (RuntimeException | LinkageError ignored) { }
        LIVE_TARGETS.remove(entity.getUUID(), entity);
        data.changed();
        return true;
    }

    /**
     * A terminal UUID must never be admitted to Minecraft's EntityLookup/section manager again.
     * Canceling the join event BEFORE registration prevents the stale-index ghost created by the
     * old discard-during-join implementation.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event == null || event.isCanceled() || event.getEntity() == null
                || !(event.getLevel() instanceof ServerLevel level) || level.getServer() == null
                || !level.getServer().isSameThread() || event.getEntity() instanceof Player) return;
        SovereignBladeTrialSavedData data = SovereignBladeTrialSavedData.get(level.getServer());
        Entity entity = event.getEntity();
        SovereignBladeTrialSavedData.TargetRecord record = data.get(entity.getUUID());
        if (!isTerminalRecord(record)) return;

        // Critical ordering: reject registration first. No EntityLookup, section, ticking or
        // tracking index is allowed to observe this stale UUID again.
        event.setCanceled(true);
        rejectTerminalReentry(entity);
        UUID owner = record.lastOwner();
        if (owner != null) {
            NetworkHandler.broadcastSovereignBladeTrialState(level,
                    entity.getX(), entity.getY(), entity.getZ(), entity.getId(), entity.getUUID(), owner,
                    record.displayName(), 0.0D, record.maxHp(), record.status(), 60, false);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (event == null || event.getServer() == null) return;
        MANAGED_TARGETS.clear();
        LIVE_TARGETS.clear();
        pendingWorldSweep = null;
        LAST_ATTACK_TICK.clear();
        BOSS_BAR_TARGET.clear();
        lastRemovalRetrySummaryTick = Long.MIN_VALUE;
        pendingRemovalRetrySummaryCount = 0;
        pendingRemovalRetrySample = null;
        pendingRemovalRetryDimension = "";
    }

    public static void handleAttack(ServerPlayer attacker) {
        if (attacker == null || attacker.getServer() == null || !attacker.isAlive() || attacker.isSpectator()) return;
        ItemStack blade = attacker.getMainHandItem();
        if (!(blade.getItem() instanceof SovereignBladeTrialSwordItem)
                || SovereignBladeTrialSwordItem.getMode(blade) != SovereignBladeTrialSwordItem.MODE_RAY_SWEEP) return;

        ServerLevel level = attacker.serverLevel();
        // Use the Overworld clock as the shared transaction clock for SavedData records
        // created in any dimension. Per-dimension day-time changes cannot shift erasure deadlines.
        long now = attacker.getServer().overworld().getGameTime();
        Long previous = LAST_ATTACK_TICK.get(attacker.getUUID());
        if (previous != null && now - previous < ATTACK_RATE_LIMIT_TICKS) return;
        LAST_ATTACK_TICK.put(attacker.getUUID(), now);

        Vec3 start = attacker.getEyePosition();
        Vec3 direction = attacker.getLookAngle().normalize();
        Vec3 requestedEnd = start.add(direction.scale(RANGE));
        var blockHit = level.clip(new ClipContext(start, requestedEnd,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker));
        Vec3 end = blockHit.getType() == HitResult.Type.MISS ? requestedEnd : blockHit.getLocation();

        Comparator<Candidate> nearestFirst = Comparator.comparingDouble(Candidate::distanceSqr);
        PriorityQueue<Candidate> nearestCandidates = new PriorityQueue<>(MAX_TARGETS_PER_SWING, nearestFirst.reversed());
        AABB rayBounds = new AABB(start, end).inflate(2.0D);
        for (Entity candidate : level.getEntities(attacker, rayBounds,
                entity -> entity != null
                        && !(entity instanceof ItemEntity)
                        && !(entity instanceof ExperienceOrb)
                        && !(entity instanceof Projectile))) {
            if (candidate == null || candidate == attacker) continue;
            // Non-combat item/XP/projectile objects are not sword targets. Any other pickable
            // entity, including creative or invulnerable players and custom boss entities, can
            // receive a record in this sword-owned health system.
            try {
                AABB bounds = candidate.getBoundingBox();
                if (bounds == null) continue;
                var intersection = bounds.inflate(0.12D).clip(start, end);
                if (intersection.isEmpty()) continue;
                Vec3 point = intersection.get();
                Candidate hit = new Candidate(candidate, point, start.distanceToSqr(point));
                if (nearestCandidates.size() < MAX_TARGETS_PER_SWING) {
                    nearestCandidates.add(hit);
                } else if (nearestFirst.compare(hit, nearestCandidates.peek()) < 0) {
                    nearestCandidates.poll();
                    nearestCandidates.add(hit);
                }
            } catch (RuntimeException ignored) {
                // A malformed target bound must not break the entire swing.
            }
        }
        List<Candidate> candidates = new ArrayList<>(nearestCandidates);
        candidates.sort(nearestFirst);
        emitRayPath(level, start, end);

        SovereignBladeTrialSavedData data = SovereignBladeTrialSavedData.get(attacker.getServer());
        UUID attackId = UUID.randomUUID();
        NetworkHandler.clearSovereignBladeTrialBossBar(attacker);
        BOSS_BAR_TARGET.remove(attacker.getUUID());
        int newlyErased = 0;
        int processedTargets = 0;
        boolean bossBarAssigned = false;

        for (Candidate candidate : candidates) {
            if (processedTargets >= MAX_TARGETS_PER_SWING) break;
            processedTargets++;
            Entity target = candidate.entity();
            SovereignBladeTrialSavedData.TargetRecord record = data.getOrCreate(target, now);
            if (record == null) {
                attacker.displayClientMessage(Component.literal("剣の独立記録が上限に達しています。既存の消滅記録は保護されました。"), true);
                break;
            }
            int previousStatus = record.status();
            double applied = record.applyInstantErasure(attackId, attacker.getUUID(), target, now, ERASURE_ANIMATION_TICKS);
            data.changed();
            boolean retryAccepted = previousStatus == SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED
                    && record.status() == SovereignBladeTrialSavedData.ERASING;
            if (applied <= 0.0D && !retryAccepted) continue;

            bindManagedEntity(target, record);
            newlyErased++;
            emitImpact(level, target);
            int remaining = ERASURE_ANIMATION_TICKS;
            boolean showBar = !bossBarAssigned;
            if (showBar) BOSS_BAR_TARGET.put(attacker.getUUID(), target.getUUID());
            bossBarAssigned = true;
            NetworkHandler.broadcastSovereignBladeTrialState(level, target.getX(), target.getY(), target.getZ(),
                    target.getId(), target.getUUID(), attacker.getUUID(), record.displayName(),
                    record.hp(), record.maxHp(), record.status(), remaining, showBar);
        }

        if (newlyErased > 0) {
            level.playSound(null, attacker.blockPosition(), SoundEvents.WITHER_SPAWN,
                    SoundSource.PLAYERS, 1.5F, 0.62F);
        } else {
            NetworkHandler.clearSovereignBladeTrialBossBar(attacker);
        }
    }

    /**
     * Right-click direct-target ability. Unlike handleAttack(), this accepts only the
     * nearest entity intersected by the server-calculated look ray; it never sweeps
     * through entities behind the selected target.
     */
    public static void handleDirectTarget(ServerPlayer attacker, InteractionHand hand) {
        if (attacker == null || hand == null || attacker.getServer() == null
                || !attacker.isAlive() || attacker.isSpectator()) return;
        ItemStack held = attacker.getItemInHand(hand);
        if (!(held.getItem() instanceof SovereignBladeTrialSwordItem)
                || SovereignBladeTrialSwordItem.getMode(held) != SovereignBladeTrialSwordItem.MODE_DIRECT_TARGET) return;

        ServerLevel level = attacker.serverLevel();
        long now = attacker.getServer().overworld().getGameTime();
        Long previous = LAST_ATTACK_TICK.get(attacker.getUUID());
        if (previous != null && now - previous < ATTACK_RATE_LIMIT_TICKS) return;
        LAST_ATTACK_TICK.put(attacker.getUUID(), now);

        Vec3 start = attacker.getEyePosition();
        Vec3 direction = attacker.getLookAngle().normalize();
        Vec3 requestedEnd = start.add(direction.scale(RANGE));
        HitResult blockHit = level.clip(new ClipContext(start, requestedEnd,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker));
        Vec3 end = blockHit.getType() == HitResult.Type.MISS ? requestedEnd : blockHit.getLocation();

        Entity selected = null;
        Vec3 selectedHitPoint = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        AABB rayBounds = new AABB(start, end).inflate(2.0D);
        for (Entity candidate : level.getEntities(attacker, rayBounds,
                entity -> entity != null
                        && !(entity instanceof ItemEntity)
                        && !(entity instanceof ExperienceOrb)
                        && !(entity instanceof Projectile))) {
            if (candidate == null || candidate == attacker) continue;
            try {
                AABB bounds = candidate.getBoundingBox();
                if (bounds == null) continue;
                var intersection = bounds.inflate(0.12D).clip(start, end);
                if (intersection.isEmpty()) continue;
                double distance = start.distanceToSqr(intersection.get());
                if (distance < nearestDistance) {
                    nearestDistance = distance;
                    selected = candidate;
                    selectedHitPoint = intersection.get();
                }
            } catch (RuntimeException ignored) {
                // Ignore only the malformed candidate; the rest of the direct ray remains valid.
            }
        }

        NetworkHandler.clearSovereignBladeTrialBossBar(attacker);
        BOSS_BAR_TARGET.remove(attacker.getUUID());
        if (selected == null) return;

        UUID attackId = UUID.randomUUID();
        SovereignBladeTrialSavedData data = SovereignBladeTrialSavedData.get(attacker.getServer());
        SovereignBladeTrialSavedData.TargetRecord record = data.getOrCreate(selected, now);
        if (record == null) {
            attacker.displayClientMessage(Component.literal("剣の独立記録が上限に達しています。既存の消滅記録は保護されました。"), true);
            return;
        }
        int previousStatus = record.status();
        double applied = record.applyInstantErasure(attackId, attacker.getUUID(), selected,
                now, ERASURE_ANIMATION_TICKS);
        data.changed();
        boolean retryAccepted = previousStatus == SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED
                && record.status() == SovereignBladeTrialSavedData.ERASING;
        if (applied <= 0.0D && !retryAccepted) return;

        bindManagedEntity(selected, record);
        BOSS_BAR_TARGET.put(attacker.getUUID(), selected.getUUID());
        emitRayPath(level, start, selectedHitPoint == null ? end : selectedHitPoint);
        emitImpact(level, selected);
        NetworkHandler.broadcastSovereignBladeTrialState(level,
                selected.getX(), selected.getY(), selected.getZ(), selected.getId(), selected.getUUID(),
                attacker.getUUID(), record.displayName(), record.hp(), record.maxHp(), record.status(),
                ERASURE_ANIMATION_TICKS, true);
        level.playSound(null, attacker.blockPosition(), SoundEvents.WITHER_SPAWN,
                SoundSource.PLAYERS, 1.65F, 0.78F);
    }

    /**
     * World mode targets every currently loaded non-player Entity in every loaded dimension,
     * including item/projectile entities. It never force-loads chunks and is capped per activation.
     */
    public static void handleWorldEntities(ServerPlayer attacker, InteractionHand hand) {
        if (attacker == null || hand == null || attacker.getServer() == null
                || !attacker.isAlive() || attacker.isSpectator()) return;
        ItemStack held = attacker.getItemInHand(hand);
        if (!(held.getItem() instanceof SovereignBladeTrialSwordItem)
                || SovereignBladeTrialSwordItem.getMode(held) != SovereignBladeTrialSwordItem.MODE_WORLD_ENTITIES) return;

        MinecraftServer server = attacker.getServer();
        long now = server.overworld().getGameTime();
        Long previous = LAST_ATTACK_TICK.get(attacker.getUUID());
        if (previous != null && now - previous < ATTACK_RATE_LIMIT_TICKS) return;
        LAST_ATTACK_TICK.put(attacker.getUUID(), now);
        if (pendingWorldSweep != null) {
            attacker.displayClientMessage(Component.literal("剣の全域消滅処理は既に進行中です。"), true);
            return;
        }

        // Snapshot is capped and contains only already-loaded objects. Actual state changes,
        // effects and persistence are spread over server ticks to avoid a 1,024-target spike.
        List<Entity> snapshot = new ArrayList<>(MAX_WORLD_TARGETS_PER_ACTIVATION);
        for (ServerLevel targetLevel : server.getAllLevels()) {
            for (Entity entity : targetLevel.getAllEntities()) {
                if (entity == null || entity instanceof Player || entity.isRemoved()) continue;
                snapshot.add(entity);
                if (snapshot.size() >= MAX_WORLD_TARGETS_PER_ACTIVATION) break;
            }
            if (snapshot.size() >= MAX_WORLD_TARGETS_PER_ACTIVATION) break;
        }

        NetworkHandler.clearSovereignBladeTrialBossBar(attacker);
        BOSS_BAR_TARGET.remove(attacker.getUUID());
        pendingWorldSweep = new PendingWorldSweep(attacker.getUUID(), UUID.randomUUID(), snapshot);
        attacker.displayClientMessage(Component.literal(
                "全域消滅を開始しました。1 tickあたり最大" + MAX_WORLD_SWEEP_UPDATES_PER_TICK + "体ずつ処理します。"), true);
    }

    /** Runs at END server tick. Work is bounded; no per-tombstone full-world scan is performed. */
    public static void tick(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return;
        SovereignBladeTrialSavedData data = SovereignBladeTrialSavedData.get(server);
        long now = server.overworld().getGameTime();

        processPendingWorldSweep(server, data, now);

        // At most this many persisted tombstones are handled each tick. REMOVAL_UNCONFIRMED
        // from older versions is deliberately retried rather than being frozen forever.
        List<SovereignBladeTrialSavedData.TargetRecord> due = data.dueRecords(now, MAX_TARGET_UPDATES_PER_TICK);
        for (SovereignBladeTrialSavedData.TargetRecord record : due) {
            ServerLevel originLevel = findLevel(server, record.dimension());
            Entity target = findLoadedEntity(server, record);
            ServerLevel targetLevel = target != null && target.level() instanceof ServerLevel foundLevel
                    ? foundLevel : originLevel;

            if (target instanceof Player) {
                record.complete(SovereignBladeTrialSavedData.PLAYER_LOGICAL_DEATH, target, now,
                        "PLAYER_LOGICAL_DEATH_ONLY");
                LIVE_TARGETS.remove(record.targetId());
                data.changed();
                sendFinalState(targetLevel, target, record, SovereignBladeTrialSavedData.PLAYER_LOGICAL_DEATH);
                continue;
            }

            if (target == null) {
                if (originLevel != null && isOriginalChunkLoaded(originLevel, record)) {
                    record.complete(SovereignBladeTrialSavedData.ERASED, null, now,
                            "UUID_LOOKUP_ABSENT_IN_LOADED_CHUNK");
                    LIVE_TARGETS.remove(record.targetId());
                    data.changed();
                    sendFinalState(originLevel, null, record, SovereignBladeTrialSavedData.ERASED);
                } else {
                    // Never force-load an unloaded chunk just to verify a tombstone.
                    if (record.status() != SovereignBladeTrialSavedData.REMOVAL_PENDING
                            && record.status() != SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED) {
                        record.beginRemovalVerification(now + 20L);
                    } else {
                        record.deferRemoval(now + 20L);
                    }
                    data.changed();
                }
                continue;
            }

            record.refreshLocatedEntity(target);
            data.changed();
            bindManagedEntity(target, record);
            boolean detached = removeAndVerifyExactEntity(target);
            if (detached) {
                record.complete(SovereignBladeTrialSavedData.ERASED, target, now,
                        "VANILLA_CALLBACK_AND_LOOKUP_DETACH_CONFIRMED");
                LIVE_TARGETS.remove(record.targetId(), target);
                data.changed();
                sendFinalState(targetLevel, target, record, SovereignBladeTrialSavedData.ERASED);
            } else {
                if (record.status() != SovereignBladeTrialSavedData.REMOVAL_PENDING
                        && record.status() != SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED) {
                    record.beginRemovalVerification(now + removalRetryDelay(record.removalAttempts()));
                } else {
                    record.deferRemoval(now + removalRetryDelay(record.removalAttempts()));
                }
                data.changed();
                if (targetLevel != null && record.removalAttempts() <= 2) {
                    pendingRemovalRetrySummaryCount++;
                    if (pendingRemovalRetrySample == null) {
                        pendingRemovalRetrySample = record.targetId();
                        pendingRemovalRetryDimension = record.dimension();
                    }
                }
            }
        }
        reportRemovalRetrySummary(now);
    }

    private static void reportRemovalRetrySummary(long now) {
        if (pendingRemovalRetrySummaryCount <= 0) return;
        if (lastRemovalRetrySummaryTick != Long.MIN_VALUE
                && now - lastRemovalRetrySummaryTick < 100L) return;
        AliceMOD.LOGGER.warn("Trial Blade removal verification remains pending; grouped retryCount={} sampleUUID={} sampleDimension={} (individual retries continue on the bounded schedule)",
                pendingRemovalRetrySummaryCount, pendingRemovalRetrySample, pendingRemovalRetryDimension);
        pendingRemovalRetrySummaryCount = 0;
        pendingRemovalRetrySample = null;
        pendingRemovalRetryDimension = "";
        lastRemovalRetrySummaryTick = now;
    }

    private static void processPendingWorldSweep(MinecraftServer server,
                                                  SovereignBladeTrialSavedData data, long now) {
        PendingWorldSweep pending = pendingWorldSweep;
        if (pending == null) return;
        int updated = 0;
        int impacts = 0;
        while (pending.cursor < pending.targets.size() && updated < MAX_WORLD_SWEEP_UPDATES_PER_TICK) {
            Entity target = pending.targets.get(pending.cursor++);
            updated++;
            if (target == null || target instanceof Player || target.isRemoved()
                    || !(target.level() instanceof ServerLevel targetLevel)
                    || targetLevel.getServer() != server) continue;
            SovereignBladeTrialSavedData.TargetRecord record = data.getOrCreate(target, now);
            if (record == null) {
                // Preserve every committed tombstone. Capacity pressure ends this activation cleanly.
                pending.cursor = pending.targets.size();
                break;
            }
            int previousStatus = record.status();
            double applied = record.applyInstantErasure(pending.attackId, pending.owner, target,
                    now, ERASURE_ANIMATION_TICKS);
            boolean retryAccepted = previousStatus == SovereignBladeTrialSavedData.REMOVAL_UNCONFIRMED
                    && record.status() == SovereignBladeTrialSavedData.ERASING;
            if (applied <= 0.0D && !retryAccepted) continue;
            bindManagedEntity(target, record);
            data.changed();
            pending.erased++;
            if (pending.barTarget == null) {
                pending.barTarget = target;
                BOSS_BAR_TARGET.put(pending.owner, target.getUUID());
                NetworkHandler.broadcastSovereignBladeTrialState(targetLevel,
                        target.getX(), target.getY(), target.getZ(), target.getId(), target.getUUID(),
                        pending.owner, record.displayName(), record.hp(), record.maxHp(), record.status(),
                        ERASURE_ANIMATION_TICKS, true);
            }
            if (impacts < MAX_WORLD_SWEEP_IMPACTS_PER_TICK) {
                emitImpact(targetLevel, target);
                impacts++;
            }
        }

        if (pending.cursor >= pending.targets.size()) {
            ServerPlayer owner = server.getPlayerList().getPlayer(pending.owner);
            if (owner != null) {
                if (pending.erased > 0) {
                    owner.serverLevel().playSound(null, owner.blockPosition(), SoundEvents.WITHER_SPAWN,
                            SoundSource.PLAYERS, 1.7F, 0.55F);
                } else {
                    NetworkHandler.clearSovereignBladeTrialBossBar(owner);
                }
                owner.displayClientMessage(Component.translatable(
                        "message.alicemod.sovereign_trial_world_result",
                        pending.erased, MAX_WORLD_TARGETS_PER_ACTIVATION), true);
            }
            pendingWorldSweep = null;
        }
    }

    private static int removalRetryDelay(int attempts) {
        return switch (Math.min(5, Math.max(0, attempts))) {
            case 0 -> 1;
            case 1 -> 2;
            case 2 -> 4;
            case 3 -> 8;
            default -> 20;
        };
    }

    private static boolean isOriginalChunkLoaded(ServerLevel level,
                                                  SovereignBladeTrialSavedData.TargetRecord record) {
        if (level == null || record == null) return false;
        net.minecraft.core.BlockPos pos = net.minecraft.core.BlockPos.containing(record.x(), record.y(), record.z());
        return level.hasChunkAt(pos);
    }

    /**
     * Removes one exact non-player instance through the vanilla callback lifecycle, then audits
     * both UUID/numeric lookup and added-to-world state. If a guard or stale callback left it
     * registered, the exact callback is replayed once inside this sword's authorization scope.
     */
    private static boolean removeAndVerifyExactEntity(Entity target) {
        if (target == null || target instanceof Player
                || !(target.level() instanceof ServerLevel level)
                || level.getServer() == null || !level.getServer().isSameThread()) return false;
        if (!UecsEntityIntegrity.isTerminalRemovalFlagged(target)) {
            try { discardManaged(target); }
            catch (RuntimeException | LinkageError failure) {
                AliceMOD.LOGGER.debug("Trial Blade public remove failed for {}: {}", target.getUUID(), failure.toString());
            }
        }
        if (UecsEntityIntegrity.confirmsTerminalRemoval(target, level)) return true;

        if (UecsEntityIntegrity.isExactObjectStillIndexed(target, level) || target.isAddedToWorld()) {
            Entity.RemovalReason reason = target.getRemovalReason();
            if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) {
                try { discardManaged(target); } catch (RuntimeException | LinkageError ignored) { }
                reason = target.getRemovalReason();
            }
            if (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED) {
                try {
                    EntityInLevelCallback callback = ((SovereignEntityLevelCallbackAccessor)(Object) target)
                            .alicemod$getLevelCallback();
                    if (callback != null && callback != EntityInLevelCallback.NULL) callback.onRemove(reason);
                } catch (Throwable callbackFailure) {
                    AliceMOD.LOGGER.debug("Trial Blade exact level callback unavailable for {}: {}",
                            target.getUUID(), callbackFailure.toString());
                }
            }
        }
        return UecsEntityIntegrity.confirmsTerminalRemoval(target, level);
    }

    public static void clearPlayer(UUID playerId) {
        if (playerId != null) {
            LAST_ATTACK_TICK.remove(playerId);
            BOSS_BAR_TARGET.remove(playerId);
        }
    }

    private static void emitRayPath(ServerLevel level, Vec3 start, Vec3 end) {
        double length = start.distanceTo(end);
        int samples = Math.min(32, Math.max(1, (int)Math.ceil(length * 0.5D)));
        for (int i = 1; i <= samples; i++) {
            Vec3 point = start.lerp(end, i / (double)samples);
            level.sendParticles(ParticleTypes.REVERSE_PORTAL, point.x, point.y, point.z,
                    1, 0.025D, 0.025D, 0.025D, 0.0D);
        }
    }

    private static void emitImpact(ServerLevel level, Entity target) {
        Vec3 center = target.position().add(0.0D, Math.max(0.2D, target.getBbHeight() * 0.5D), 0.0D);
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, center.x, center.y, center.z,
                24, Math.max(0.25D, target.getBbWidth() * 0.55D),
                Math.max(0.25D, target.getBbHeight() * 0.45D),
                Math.max(0.25D, target.getBbWidth() * 0.55D), 0.08D);
        level.sendParticles(ParticleTypes.END_ROD, center.x, center.y, center.z,
                8, 0.45D, 0.55D, 0.45D, 0.035D);
    }

    private static void sendFinalState(ServerLevel level, Entity target,
                                       SovereignBladeTrialSavedData.TargetRecord record, int status) {
        UUID owner = record.lastOwner();
        if (owner == null || level == null) return;
        boolean showBar = record.targetId().equals(BOSS_BAR_TARGET.get(owner));
        double x = target == null ? record.x() : target.getX();
        double y = target == null ? record.y() : target.getY();
        double z = target == null ? record.z() : target.getZ();
        int entityId = target == null ? record.entityId() : target.getId();
        UUID targetId = target == null ? record.targetId() : target.getUUID();
        NetworkHandler.broadcastSovereignBladeTrialState(level, x, y, z, entityId, targetId, owner,
                record.displayName(), record.hp(), record.maxHp(), status, 60, showBar);
    }

    private static ServerLevel findLevel(MinecraftServer server, String dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().toString().equals(dimension)) return level;
        }
        return null;
    }

    private static Entity findLoadedEntity(MinecraftServer server, SovereignBladeTrialSavedData.TargetRecord record) {
        if (server == null || record == null) return null;
        Entity exact = LIVE_TARGETS.get(record.targetId());
        if (exact != null && record.targetId().equals(exact.getUUID())
                && exact.level() instanceof ServerLevel exactLevel && exactLevel.getServer() == server) return exact;
        // UUID lookup is indexed. Never fall back to getAllEntities() for every tombstone:
        // that old O(tombstones × loaded entities) path caused severe tick amplification.
        for (ServerLevel level : server.getAllLevels()) {
            Entity byUuid = level.getEntity(record.targetId());
            if (matchesRecord(byUuid, record)) return byUuid;
        }
        return null;
    }

    private static boolean matchesRecord(Entity entity, SovereignBladeTrialSavedData.TargetRecord record) {
        // UUID is authoritative. entityType remains in SavedData for diagnostics only;
        // a replacement with the same UUID cannot bypass the tombstone by changing class.
        return entity != null && record.targetId().equals(entity.getUUID());
    }

    private record Candidate(Entity entity, Vec3 point, double distanceSqr) {}
}
