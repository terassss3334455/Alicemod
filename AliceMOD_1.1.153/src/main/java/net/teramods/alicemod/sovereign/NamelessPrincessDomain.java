package net.teramods.alicemod.sovereign;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.teramods.alicemod.util.PrincessCombat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cached, server-authoritative sovereignty-domain membership.
 * The domain is a 256-block horizontal radius cylinder centered on the original summon point,
 * not on the Princess' moving/teleporting render transform.
 */
public final class NamelessPrincessDomain {
    public static final double RADIUS = 256.0D;
    public static final double RADIUS_SQR = RADIUS * RADIUS;

    private static volatile DomainSnapshot snapshot = DomainSnapshot.INACTIVE;
    private static MinecraftServer cachedServer;
    private static int cachedServerTick = Integer.MIN_VALUE;
    private static final ConcurrentHashMap<ServerLevel, AegisWearerSnapshot> AEGIS_WEARER_CACHE = new ConcurrentHashMap<>();
    private record AegisWearerSnapshot(int serverTick, List<ServerPlayer> wearers) { }

    private NamelessPrincessDomain() { }

    private static boolean alicemod$blockedForeignDomainMutation(String operation) {
        return NamelessAegisForeignJarGate.shouldBlockManagedActorMutation(
                NamelessPrincessDomain.class, "nameless-princess-domain", "alicemod", operation);
    }

    private record DomainSnapshot(boolean active, String dimension, double x, double z) {
        private static final DomainSnapshot INACTIVE = new DomainSnapshot(false, "", 0.0D, 0.0D);
    }

    public static void refresh(MinecraftServer server, PrincessPresenceSavedData actor) {
        if (alicemod$blockedForeignDomainMutation("NamelessPrincessDomain.refresh")) return;
        if (server == null) { clear(); return; }
        int tick = server.getTickCount();
        if (cachedServer == server && cachedServerTick == tick) return;
        synchronized (NamelessPrincessDomain.class) {
            if (cachedServer == server && cachedServerTick == tick) return;
            if (actor != null && actor.isPresent() && actor.hasDomainOrigin()
                    && actor.dimension() != null && !actor.dimension().isBlank()) {
                snapshot = new DomainSnapshot(true, actor.dimension(), actor.domainOriginX(), actor.domainOriginZ());
            } else {
                snapshot = DomainSnapshot.INACTIVE;
            }
            cachedServer = server;
            cachedServerTick = tick;
            AEGIS_WEARER_CACHE.clear();
        }
    }

    public static void clear() {
        if (alicemod$blockedForeignDomainMutation("NamelessPrincessDomain.clear")) return;
        synchronized (NamelessPrincessDomain.class) {
            snapshot = DomainSnapshot.INACTIVE;
            cachedServer = null;
            cachedServerTick = Integer.MIN_VALUE;
            AEGIS_WEARER_CACHE.clear();
        }
    }

    /** Invalidate only the equipment-membership snapshot; field geometry and protection remain unchanged. */
    public static void invalidateAegisWearerCache(Entity entity) {
        if (entity instanceof ServerPlayer player && player.serverLevel() != null) {
            AEGIS_WEARER_CACHE.remove(player.serverLevel());
        }
    }

    public static void clearAegisWearerCache() {
        AEGIS_WEARER_CACHE.clear();
    }

    private static List<ServerPlayer> aegisWearers(ServerLevel level) {
        int tick = level.getServer().getTickCount();
        AegisWearerSnapshot existing = AEGIS_WEARER_CACHE.get(level);
        if (existing != null && existing.serverTick() == tick) return existing.wearers();
        synchronized (AEGIS_WEARER_CACHE) {
            existing = AEGIS_WEARER_CACHE.get(level);
            if (existing != null && existing.serverTick() == tick) return existing.wearers();
            ArrayList<ServerPlayer> found = new ArrayList<>();
            for (ServerPlayer player : level.players()) {
                if (NamelessAegisProtection.isCurrentlyWearing(player)) found.add(player);
            }
            List<ServerPlayer> immutable = List.copyOf(found);
            AEGIS_WEARER_CACHE.put(level, new AegisWearerSnapshot(tick, immutable));
            return immutable;
        }
    }

    private static DomainSnapshot resolve(Level level) {
        if (!(level instanceof ServerLevel serverLevel) || level.isClientSide) return DomainSnapshot.INACTIVE;
        MinecraftServer server = serverLevel.getServer();
        int tick = server.getTickCount();
        if (cachedServer != server || cachedServerTick != tick) {
            refresh(server, PrincessPresenceSavedData.get(server));
        }
        DomainSnapshot value = snapshot;
        if (!value.active() || !serverLevel.dimension().location().toString().equals(value.dimension()))
            return DomainSnapshot.INACTIVE;
        return value;
    }

    public static boolean contains(Entity entity) {
        return entity != null && contains(entity.level(), entity.getX(), entity.getZ());
    }

    public static boolean contains(Level level, BlockPos pos) {
        return pos != null && contains(level, pos.getX() + 0.5D, pos.getZ() + 0.5D);
    }

    public static boolean contains(Level level, double x, double z) {
        DomainSnapshot value = resolve(level);
        if (!value.active() || !Double.isFinite(x) || !Double.isFinite(z)) return false;
        double dx = x - value.x();
        double dz = z - value.z();
        return dx * dx + dz * dz <= RADIUS_SQR;
    }

    /** Every non-Princess entity is paused while inside the sovereignty field.
     * The authority still runs independently and places every target in the erasure queue.
     */
    public static boolean shouldSuspendExternalEntity(Entity entity) {
        if (entity == null || entity.isRemoved() || entity instanceof Player
                || SovereignPriorityController.isFinalizing(entity)
                || SovereignPriorityController.isOwnedCombatAttack(entity)) return false;
        boolean princessField = contains(entity);
        boolean aegisField = !princessField && containsAegisField(entity.level(), entity.getX(), entity.getY(), entity.getZ());
        boolean inside = princessField || aegisField;
        boolean allowedFaction = PrincessCombat.isProtectedFaction(entity);
        if (inside && !allowedFaction && SovereignCrossModDiagnostics.isEnabled()) {
            SovereignCrossModDiagnostics.trace("FIELD_TICK_GATE", entity,
                    "FOREIGN_ENTITY_TICK_SUPPRESSED", "field=" + (princessField ? "PRINCESS_RADIUS_256" : "AEGIS_RADIUS_50"));
        }
        return inside && !allowedFaction;
    }


    /** Union used only by foreign-operation suppression; Princess-only ownership checks keep contains(). */
    public static boolean containsAnySuppressionField(Entity entity) {
        return entity != null && (contains(entity)
                || containsAegisField(entity.level(), entity.getX(), entity.getY(), entity.getZ()));
    }

    /** 50-block field projected by any currently equipped Aegis chestplate wearer. */
    public static boolean containsAegisField(Level level, double x, double y, double z) {
        if (!(level instanceof ServerLevel serverLevel) || level.isClientSide
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return false;
        final double rangeSqr = 50.0D * 50.0D;
        // Player equipment membership is sampled once per level/server tick rather than
        // scanning all online players for every entity/block/fluid tick. Coordinates stay
        // live so movement within the tick cannot stale the 50-block field.
        for (ServerPlayer wearer : aegisWearers(serverLevel)) {
            if (wearer.serverLevel() != serverLevel) continue;
            double dx = x - wearer.getX();
            double dy = y - wearer.getY();
            double dz = z - wearer.getZ();
            if (dx * dx + dy * dy + dz * dz <= rangeSqr) return true;
        }
        return false;
    }

    /** All scheduled block work is subordinate to the field; direct reconstruction writes are unaffected. */
    public static boolean shouldSuspendExternalBlock(Level level, BlockPos pos, Block block) {
        boolean blocked = block != null && !block.defaultBlockState().isAir()
                && (contains(level, pos) || containsAegisField(level, pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D));
        if (blocked && SovereignCrossModDiagnostics.isEnabled()) SovereignCrossModDiagnostics.trace("FIELD_BLOCK_TICK_GATE", null, "FOREIGN_BLOCK_TICK_SUPPRESSED", "pos=" + pos);
        return blocked;
    }

    /** Fluid flow and scheduled fluid work are stopped inside the field. */
    public static boolean shouldSuspendExternalFluid(Level level, BlockPos pos, Fluid fluid) {
        boolean blocked = fluid != null && fluid != Fluids.EMPTY
                && (contains(level, pos) || containsAegisField(level, pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D));
        if (blocked && SovereignCrossModDiagnostics.isEnabled()) SovereignCrossModDiagnostics.trace("FIELD_FLUID_TICK_GATE", null, "FOREIGN_FLUID_TICK_SUPPRESSED", "fluid=" + fluid + " pos=" + pos);
        return blocked;
    }

    /** Block entities of every namespace are inert while their position is under sovereignty. */
    public static boolean shouldSuspendExternalBlockEntity(BlockEntity blockEntity) {
        boolean blocked = blockEntity != null && blockEntity.getLevel() != null
                && (contains(blockEntity.getLevel(), blockEntity.getBlockPos())
                || containsAegisField(blockEntity.getLevel(), blockEntity.getBlockPos().getX() + 0.5D,
                blockEntity.getBlockPos().getY() + 0.5D, blockEntity.getBlockPos().getZ() + 0.5D));
        if (blocked && SovereignCrossModDiagnostics.isEnabled()) SovereignCrossModDiagnostics.trace("FIELD_BLOCK_ENTITY_GATE", null,
                "FOREIGN_BLOCK_ENTITY_TICK_SUPPRESSED", "type=" + blockEntity.getType() + " pos=" + blockEntity.getBlockPos());
        return blocked;
    }

    /** Keep normal chunk/dimension lifecycle intact; block only in-domain kill/discard by foreign systems. */
    public static boolean shouldBlockRemoval(Entity entity, Entity.RemovalReason reason) {
        if (entity == null || reason == null
                || !(contains(entity) || containsAegisField(entity.level(), entity.getX(), entity.getY(), entity.getZ()))
                || PrincessCombat.isProtectedFaction(entity)) return false;
        if (SovereignPriorityController.isFinalizing(entity)) return false;
        boolean blocked = reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED;
        if (blocked && SovereignCrossModDiagnostics.isEnabled()) SovereignCrossModDiagnostics.trace("FIELD_REMOVAL_GATE", entity, "FOREIGN_REMOVAL_SUPPRESSED",
                "reason=" + reason + " field=" + (contains(entity) ? "PRINCESS_RADIUS_256" : "AEGIS_RADIUS_50"));
        return blocked;
    }

}
