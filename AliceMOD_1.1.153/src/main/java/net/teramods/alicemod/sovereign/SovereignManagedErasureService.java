package net.teramods.alicemod.sovereign;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.AliceVfxPacket;
import net.teramods.alicemod.network.NetworkHandler;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

/** Shared 60-tick digital-erasure lifecycle for manager-owned objects with no Entity/UUID. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignManagedErasureService {
    private static final int DURATION = 60;
    private static final int MAX_RETRIES = 20;
    private static final Map<String, Entry> ACTIVE = new ConcurrentHashMap<>();
    private SovereignManagedErasureService() { }

    /** Exact adapter-owned instance currently in its 60-tick erasure lifecycle. */
    public static boolean isActiveTargetInstance(Object instance) {
        if (instance == null) return false;
        for (Entry entry : ACTIVE.values()) {
            if (entry.exactInstance() == instance || entry.target() == instance
                    || entry.target().instance() == instance) return true;
        }
        return false;
    }

    /** Stable-key form for adapters whose death event carries an identity key rather than the object. */
    public static boolean isActiveStableIdentity(String adapterId, String stableIdentityKey) {
        if (adapterId == null || stableIdentityKey == null) return false;
        for (Entry entry : ACTIVE.values()) {
            if (adapterId.equals(entry.adapterId())
                    && stableIdentityKey.equals(entry.stableIdentityKey())) return true;
        }
        return false;
    }

    /** True while any manager-owned erasure owned by this Actor/player is unfinished. */
    public static boolean hasActiveForOwner(UUID ownerId) {
        if (ownerId == null) return false;
        for (Entry entry : ACTIVE.values()) {
            if (!ownerId.equals(entry.ownerId())) continue;
            try {
                if (entry.target() == null || !entry.target().isPresent()) continue;
            } catch (Throwable ignored) {
                // A failing adapter cannot hold the integrated-world reconstruction hostage.
                continue;
            }
            return true;
        }
        return false;
    }

    private record Entry(String key, String adapterId, UUID ownerId, String dimension, long startedAt,
                         SovereignManagedTargetAdapter adapter, SovereignManagedTargetAdapter.Target target,
                         Object exactInstance, String stableIdentityKey, int retries,
                         SovereignReentryPresentation completionPresentation) { }

    public static int beginNearby(ServerLevel level, Vec3 center, double radius, UUID ownerId, int maxTargets) {
        return beginNearby(level, center, radius, ownerId, maxTargets, null);
    }

    public static int beginNearby(ServerLevel level, Vec3 center, double radius, UUID ownerId, int maxTargets,
                                  SovereignReentryPresentation completionPresentation) {
        if (level == null || center == null || ownerId == null || radius < 0.0D || maxTargets <= 0) return 0;
        int started = 0;
        boolean princessRejectedCandidate = false;
        double radiusSqr = radius * radius;
        for (SovereignManagedTargetAdapter adapter : SovereignManagedTargetRegistry.snapshot()) {
            if (started >= maxTargets) break;
            try {
                var targets = adapter.findTargets(level, center, radius);
                if (targets == null) continue;
                for (SovereignManagedTargetAdapter.Target target : targets) {
                    if (started >= maxTargets) break;
                    if (target == null || target.instance() == null || target.stableIdentityKey() == null
                            || target.stableIdentityKey().isBlank() || target.position() == null
                            || target.position().distanceToSqr(center) > radiusSqr) continue;
                    if (!target.canBeErased(ownerId)) {
                        princessRejectedCandidate = true;
                        continue;
                    }
                    String identity = SovereignAggressiveIsolation.prepareManagedIdentity(
                            target.instance(), adapter.adapterId(), target.stableIdentityKey());
                    if (identity.isBlank() || SovereignAggressiveIsolation.isManagedObjectBlocked(
                            level, target.instance(), adapter.adapterId(), target.stableIdentityKey())) {
                        princessRejectedCandidate = true;
                        continue;
                    }
                    String key = level.dimension().location() + "|" + adapter.adapterId() + "|" + identity;
                    Entry entry = new Entry(key, adapter.adapterId(), ownerId,
                            level.dimension().location().toString(), level.getGameTime(), adapter, target,
                            target.instance(), target.stableIdentityKey(), 0, completionPresentation);
                    if (ACTIVE.putIfAbsent(key, entry) != null) continue;
                    try {
                        target.beginErasure(ownerId, DURATION);
                        Vec3 pos = target.position();
                        NetworkHandler.sendVfx(level, pos, 180.0D, new AliceVfxPacket(10,
                                pos.x, pos.y, pos.z, 0.0D, 0.0D, 0.0D, 2.0F, 2.0F,
                                (int)(level.getGameTime() & 0x7fffffff)));
                        started++;
                    } catch (Throwable failure) {
                        ACTIVE.remove(key, entry);
                        princessRejectedCandidate = true;
                        AliceMOD.LOGGER.warn("Managed target adapter {} could not start erasure: {}",
                                adapter.adapterId(), failure.toString());
                    }
                }
            } catch (Throwable failure) {
                AliceMOD.LOGGER.warn("Managed target adapter {} failed to enumerate nearby targets: {}",
                        adapter.adapterId(), failure.toString());
            }
        }
        if (completionPresentation == SovereignReentryPresentation.PRINCESS) {
            if (started > 0) {
                // Preserve the adapter's existing 60-tick presentation, but never wait for
                // its isPresent()/removal acknowledgement before re-entry is committed.
                SovereignWorldReentryService.request(level, SovereignReentryPresentation.PRINCESS,
                        ownerId, "princess-managed-erasure-attempt", DURATION + 2);
            } else if (princessRejectedCandidate) {
                SovereignWorldReentryService.requestPrincessCompletion(level, ownerId,
                        "princess-managed-erasure-rejected", 2);
            }
        }
        return started;
    }



    /**
     * Direct-ray targeting for non-Entity manager-owned actors. Only adapters that explicitly
     * expose an actor within the ray corridor are queried; identity still comes from the adapter.
     */
    public static int beginModuleTargets(ServerLevel level, String sourceJar, String namespace,
                                         UUID ownerId, int maxTargets) {
        if (level == null || ownerId == null || maxTargets <= 0
                || sourceJar == null || sourceJar.isBlank()) return 0;
        int started = 0;
        String requestedNamespace = namespace == null ? "" : namespace;
        Vec3 center = Vec3.ZERO;
        double radius = Double.MAX_VALUE;
        double radiusSqr = Double.POSITIVE_INFINITY;
        for (SovereignManagedTargetAdapter adapter : SovereignManagedTargetRegistry.snapshot()) {
            if (started >= maxTargets) break;
            try {
                var targets = adapter.findTargets(level, center, radius);
                if (targets == null) continue;
                for (SovereignManagedTargetAdapter.Target target : targets) {
                    if (started >= maxTargets) break;
                    if (target == null || target.instance() == null || target.instance() instanceof net.minecraft.world.entity.Entity
                            || target.stableIdentityKey() == null || target.stableIdentityKey().isBlank()
                            || target.position() == null || target.position().distanceToSqr(center) > radiusSqr
                            || !target.canBeErased(ownerId)) continue;
                    String ownerJar = adapter.ownerSourceJar(target);
                    String ownerMod = adapter.ownerNamespace();
                    if (!sourceJar.equals(ownerJar)
                            && (requestedNamespace.isBlank() || !requestedNamespace.equals(ownerMod))) continue;
                    String identity = SovereignAggressiveIsolation.prepareManagedIdentity(
                            target.instance(), adapter.adapterId(), target.stableIdentityKey());
                    if (identity.isBlank() || SovereignAggressiveIsolation.isManagedObjectBlocked(
                            level, target.instance(), adapter.adapterId(), target.stableIdentityKey())) continue;
                    String key = level.dimension().location() + "|" + adapter.adapterId() + "|" + identity;
                    Entry entry = new Entry(key, adapter.adapterId(), ownerId,
                            level.dimension().location().toString(), level.getGameTime(), adapter, target,
                            target.instance(), target.stableIdentityKey(), 0, null);
                    if (ACTIVE.putIfAbsent(key, entry) != null) continue;
                    try {
                        target.beginErasure(ownerId, DURATION);
                        Vec3 pos = target.position();
                        NetworkHandler.sendVfx(level, pos, 180.0D, new AliceVfxPacket(10,
                                pos.x, pos.y, pos.z, 0.0D, 0.0D, 0.0D, 2.0F, 2.0F,
                                (int)(level.getGameTime() & 0x7fffffff)));
                        started++;
                    } catch (Throwable failure) {
                        ACTIVE.remove(key, entry);
                        AliceMOD.LOGGER.warn("Managed module adapter {} could not start erasure: {}",
                                adapter.adapterId(), failure.toString());
                    }
                }
            } catch (Throwable failure) {
                AliceMOD.LOGGER.warn("Managed module adapter {} failed enumeration: {}",
                        adapter.adapterId(), failure.toString());
            }
        }
        return started;
    }

    public static int sealModuleAlongRay(ServerLevel level, Vec3 start, Vec3 end, double corridorRadius,
                                         UUID ownerId) {
        if (level == null || start == null || end == null || ownerId == null) return 0;
        Vec3 delta = end.subtract(start);
        double lengthSqr = delta.lengthSqr();
        if (lengthSqr < 1.0E-6D) return 0;
        Vec3 center = start.add(end).scale(0.5D);
        double searchRadius = Math.sqrt(lengthSqr) * 0.5D + Math.max(0.25D, corridorRadius);
        double corridorSqr = Math.max(0.25D, corridorRadius) * Math.max(0.25D, corridorRadius);
        SovereignManagedTargetAdapter selectedAdapter = null;
        SovereignManagedTargetAdapter.Target selectedTarget = null;
        double bestAlong = Double.POSITIVE_INFINITY;
        double bestDistance = Double.POSITIVE_INFINITY;
        java.util.Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (SovereignManagedTargetAdapter adapter : SovereignManagedTargetRegistry.snapshot()) {
            try {
                var targets = adapter.findTargets(level, center, searchRadius);
                if (targets == null) continue;
                for (SovereignManagedTargetAdapter.Target target : targets) {
                    if (target == null || target.instance() == null || target.instance() instanceof net.minecraft.world.entity.Entity
                            || target.position() == null || target.stableIdentityKey() == null
                            || target.stableIdentityKey().isBlank() || !target.canBeErased(ownerId)
                            || !seen.add(target.instance())) continue;
                    Vec3 offset = target.position().subtract(start);
                    double t = offset.dot(delta) / lengthSqr;
                    if (t < 0.0D || t > 1.0D) continue;
                    Vec3 closest = start.add(delta.scale(t));
                    double distance = closest.distanceToSqr(target.position());
                    if (distance > corridorSqr) continue;
                    if (t < bestAlong || (Double.compare(t, bestAlong) == 0 && distance < bestDistance)) {
                        bestAlong = t; bestDistance = distance;
                        selectedAdapter = adapter; selectedTarget = target;
                    }
                }
            } catch (Throwable failure) {
                AliceMOD.LOGGER.warn("Managed module ray adapter {} failed: {}", adapter.adapterId(), failure.toString());
            }
        }
        if (selectedAdapter == null || selectedTarget == null) return 0;
        return SovereignModuleIsolation.sealFromManagedTarget(level, selectedAdapter, selectedTarget, ownerId);
    }

    public static int beginAlongRay(ServerLevel level, Vec3 start, Vec3 end, double corridorRadius,
                                    UUID ownerId, int maxTargets) {
        return beginAlongRay(level, start, end, corridorRadius, ownerId, maxTargets, null);
    }

    public static int beginAlongRay(ServerLevel level, Vec3 start, Vec3 end, double corridorRadius,
                                    UUID ownerId, int maxTargets,
                                    SovereignReentryPresentation completionPresentation) {
        if (level == null || start == null || end == null || ownerId == null || maxTargets <= 0) return 0;
        Vec3 delta = end.subtract(start);
        double lengthSqr = delta.lengthSqr();
        if (lengthSqr < 1.0E-6D) return 0;
        Vec3 center = start.add(end).scale(0.5D);
        double searchRadius = Math.sqrt(lengthSqr) * 0.5D + Math.max(0.25D, corridorRadius);
        double corridorSqr = Math.max(0.25D, corridorRadius) * Math.max(0.25D, corridorRadius);

        // Choose the nearest manager-owned target along the ray, independent of adapter order.
        SovereignManagedTargetAdapter selectedAdapter = null;
        SovereignManagedTargetAdapter.Target selectedTarget = null;
        double bestAlong = Double.POSITIVE_INFINITY;
        double bestDistance = Double.POSITIVE_INFINITY;
        java.util.Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (SovereignManagedTargetAdapter adapter : SovereignManagedTargetRegistry.snapshot()) {
            try {
                var targets = adapter.findTargets(level, center, searchRadius);
                if (targets == null) continue;
                for (SovereignManagedTargetAdapter.Target target : targets) {
                    if (target == null || target.instance() == null || target.position() == null
                            || target.stableIdentityKey() == null || target.stableIdentityKey().isBlank()
                            || !target.canBeErased(ownerId) || !seen.add(target.instance())) continue;
                    String candidateIdentity = SovereignAggressiveIsolation.prepareManagedIdentity(
                            target.instance(), adapter.adapterId(), target.stableIdentityKey());
                    if (candidateIdentity.isBlank() || SovereignAggressiveIsolation.isManagedObjectBlocked(
                            level, target.instance(), adapter.adapterId(), target.stableIdentityKey())) continue;
                    Vec3 offset = target.position().subtract(start);
                    double t = offset.dot(delta) / lengthSqr;
                    if (t < 0.0D || t > 1.0D) continue;
                    Vec3 closest = start.add(delta.scale(t));
                    double distance = closest.distanceToSqr(target.position());
                    if (distance > corridorSqr) continue;
                    if (t < bestAlong || (Double.compare(t, bestAlong) == 0 && distance < bestDistance)) {
                        bestAlong = t;
                        bestDistance = distance;
                        selectedAdapter = adapter;
                        selectedTarget = target;
                    }
                }
            } catch (Throwable failure) {
                AliceMOD.LOGGER.warn("Managed target adapter {} failed direct-ray enumeration: {}",
                        adapter.adapterId(), failure.toString());
            }
        }
        if (selectedAdapter == null || selectedTarget == null) return 0;

        try {
            String identity = SovereignAggressiveIsolation.prepareManagedIdentity(
                    selectedTarget.instance(), selectedAdapter.adapterId(), selectedTarget.stableIdentityKey());
            if (identity.isBlank() || SovereignAggressiveIsolation.isManagedObjectBlocked(
                    level, selectedTarget.instance(), selectedAdapter.adapterId(), selectedTarget.stableIdentityKey())) return 0;
            String key = level.dimension().location() + "|" + selectedAdapter.adapterId() + "|" + identity;
            Entry entry = new Entry(key, selectedAdapter.adapterId(), ownerId,
                    level.dimension().location().toString(), level.getGameTime(), selectedAdapter, selectedTarget,
                    selectedTarget.instance(), selectedTarget.stableIdentityKey(), 0, completionPresentation);
            if (ACTIVE.putIfAbsent(key, entry) != null) return 0;
            try {
                selectedTarget.beginErasure(ownerId, DURATION);
                Vec3 pos = selectedTarget.position();
                NetworkHandler.sendVfx(level, pos, 180.0D, new AliceVfxPacket(10,
                        pos.x, pos.y, pos.z, 0.0D, 0.0D, 0.0D, 2.0F, 2.0F,
                        (int)(level.getGameTime() & 0x7fffffff)));
                return 1;
            } catch (Throwable failure) {
                ACTIVE.remove(key, entry);
                AliceMOD.LOGGER.warn("Managed target adapter {} could not start direct-ray erasure: {}",
                        selectedAdapter.adapterId(), failure.toString());
                return 0;
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.warn("Managed direct-ray target {} failed exact identity setup: {}",
                    selectedAdapter.adapterId(), failure.toString());
            return 0;
        }
    }


    private static void sealAndNotify(ServerLevel level, Entry entry) {
        String token = SovereignAggressiveIsolation.prepareManagedIdentity(
                entry.exactInstance(), entry.adapterId(), entry.stableIdentityKey());
        SovereignAggressiveIsolation.sealManagedObject(level, entry.exactInstance(),
                entry.adapterId(), entry.stableIdentityKey());
        try {
            entry.target().afterConfirmedErasure(entry.ownerId(), token);
        } catch (Throwable failure) {
            AliceMOD.LOGGER.warn("Managed target adapter {} presentation cleanup failed for {}: {}",
                    entry.adapterId(), entry.stableIdentityKey(), failure.toString());
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ACTIVE.isEmpty()) return;
        MinecraftServer server = event.getServer();
        for (Entry entry : ACTIVE.values()) {
            ResourceLocation dimension = ResourceLocation.tryParse(entry.dimension());
            ServerLevel level = dimension == null ? null
                    : server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
            if (level == null) {
                // A missing dimension must not leave a manager-owned erasure pending
                // forever. This is a bounded terminal outcome; Princess work falls back
                // to rebuilding the active same-save world from the Overworld context.
                if (ACTIVE.remove(entry.key(), entry)) {
                    AliceMOD.LOGGER.warn("Managed target erasure dimension disappeared before completion: adapter={} key={} dimension={}",
                            entry.adapterId(), entry.stableIdentityKey(), entry.dimension());
                    requestCompletionReentry(server.overworld(), entry);
                }
                continue;
            }
            int age = (int)Math.max(0L, level.getGameTime() - entry.startedAt());
            try {
                if (age < DURATION) {
                    if (!entry.target().isPresent()) {
                        // The owning manager is authoritative for a non-Entity actor. A stable
                        // key is sealed as soon as that exact identity is absent, even when a
                        // hostile manager removed it before the presentation timer completed.
                        ACTIVE.remove(entry.key(), entry);
                        sealAndNotify(level, entry);
                        requestCompletionReentry(level, entry);
                        continue;
                    }
                    entry.target().tickErasure(entry.ownerId(), age, DURATION);
                    continue;
                }
                if (entry.target().isPresent()) entry.target().erase(entry.ownerId());
                boolean absent = !entry.target().isPresent();
                if (absent) {
                    ACTIVE.remove(entry.key(), entry);
                    sealAndNotify(level, entry);
                    requestCompletionReentry(level, entry);
                } else if (entry.retries() + 1 >= MAX_RETRIES) {
                    ACTIVE.remove(entry.key(), entry);
                    AliceMOD.LOGGER.warn("Managed target erasure did not confirm removal after its bounded retry budget: adapter={} key={}",
                            entry.adapterId(), entry.stableIdentityKey());
                    requestCompletionReentry(level, entry);
                } else {
                    ACTIVE.put(entry.key(), new Entry(entry.key(), entry.adapterId(), entry.ownerId(),
                            entry.dimension(), entry.startedAt(), entry.adapter(), entry.target(),
                            entry.exactInstance(), entry.stableIdentityKey(), entry.retries() + 1,
                            entry.completionPresentation()));
                }
            } catch (Throwable failure) {
                ACTIVE.remove(entry.key(), entry);
                AliceMOD.LOGGER.warn("Managed target erasure adapter {} failed for key {}: {}",
                        entry.adapterId(), entry.stableIdentityKey(), failure.toString());
                // The adapter exception ends this exact transaction. Preserve the
                // configured completion boundary instead of waiting for a retry forever.
                requestCompletionReentry(level, entry);
            }
        }
    }

    private static void requestCompletionReentry(ServerLevel level, Entry entry) {
        if (level == null || entry == null || entry.completionPresentation() == null) return;
        if (entry.completionPresentation() == SovereignReentryPresentation.PRINCESS) {
            SovereignWorldReentryService.requestPrincessCompletion(level, entry.ownerId(),
                    "princess-managed-target-complete", 2);
        } else {
            SovereignWorldReentryService.request(level, entry.completionPresentation(), entry.ownerId(),
                    "sovereign-blade-direct-managed-target-complete");
        }
    }
}
