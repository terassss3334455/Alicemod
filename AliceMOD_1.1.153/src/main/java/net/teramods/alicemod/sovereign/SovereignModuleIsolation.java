package net.teramods.alicemod.sovereign;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.util.PrincessCombat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Explicit mod-JAR isolation selected by the Digital Severance Blade.
 * A JAR is blocked only after the player deliberately selects one of its live entities.
 * This is intentionally separate from instance tombstones and from generic class/type filters.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignModuleIsolation {
    private static final int MAX_ENTITY_PURGE = 8192;
    private static final int MAX_WORLD_MODULES = 256;
    private static final int MAX_WORLD_ENTITY_INSPECTION = 16384;
    private static final CopyOnWriteArrayList<ModuleAdapter> ADAPTERS = new CopyOnWriteArrayList<>();

    /** Integration point for known managers whose actors/render records are not Minecraft Entities. */
    public interface ModuleAdapter {
        String adapterId();
        default int removeModule(ServerLevel level, String sourceJar, String namespace, UUID attackerId) { return 0; }
        default void sealModule(String sourceJar, String namespace) { }
        default void syncModule(ServerPlayer player, String sourceJar, String namespace) { }
    }

    private SovereignModuleIsolation() { }

    public static void registerAdapter(ModuleAdapter adapter) {
        if (adapter == null || adapter.adapterId() == null || adapter.adapterId().isBlank())
            throw new IllegalArgumentException("A module adapter requires a stable adapterId");
        ADAPTERS.removeIf(existing -> existing.adapterId().equals(adapter.adapterId()));
        ADAPTERS.add(adapter);
    }

    public static void unregisterAdapter(String adapterId) {
        if (adapterId != null) ADAPTERS.removeIf(adapter -> adapter.adapterId().equals(adapterId));
    }

    public static List<ModuleAdapter> adapters() { return List.copyOf(ADAPTERS); }

    /** Uses the same exact CodeSource string as the existing UECS/JAR audit. */
    public static String sourceJarOf(Class<?> type) {
        return SovereignAggressiveIsolation.sourceLocationOf(type);
    }

    public static boolean isOwnAliceModule(Entity entity) {
        if (entity == null) return true;
        try {
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (key != null && AliceMOD.MODID.equals(key.getNamespace())) return true;
        } catch (Throwable ignored) { }
        String jar = sourceJarOf(entity.getClass()).toLowerCase(java.util.Locale.ROOT);
        return jar.contains("alicemod") || entity.getClass().getName().startsWith("net.teramods.alicemod.");
    }

    /** Stable JAR artifact key used to match client/server CodeSource paths in multiplayer. */
    public static String sourceJarArtifact(String sourceJar) {
        if (sourceJar == null || sourceJar.isBlank()) return "";
        String source = sourceJar.replace('\\', '/').toLowerCase(java.util.Locale.ROOT);
        int archiveBoundary = source.lastIndexOf("!/");
        if (archiveBoundary >= 0) source = source.substring(0, archiveBoundary);
        int separator = source.lastIndexOf('/');
        String artifact = separator >= 0 ? source.substring(separator + 1) : source;
        int jarSuffix = artifact.indexOf(".jar");
        int zipSuffix = artifact.indexOf(".zip");
        int suffix = jarSuffix >= 0 ? jarSuffix + 4 : (zipSuffix >= 0 ? zipSuffix + 4 : -1);
        return suffix > 0 ? artifact.substring(0, suffix) : artifact;
    }

    private static boolean isProtectedCoreSource(String sourceJar) {
        if (sourceJar == null || sourceJar.isBlank()) return true;
        String source = sourceJar.replace('\\', '/').toLowerCase(java.util.Locale.ROOT);
        if (source.startsWith("jrt:")) return true;

        // Inspect only the JAR artifact name, never the containing path. CurseForge instance
        // folders themselves contain words such as "minecraft" and "forge".
        String artifact = sourceJarArtifact(sourceJar);
        return artifact.startsWith("client-1.20.1") || artifact.startsWith("server-1.20.1")
                || artifact.startsWith("minecraft-") || artifact.startsWith("forge-1.20.1")
                || artifact.startsWith("fmlcore-") || artifact.startsWith("fmlloader-")
                || artifact.startsWith("eventbus-") || artifact.startsWith("modlauncher-")
                || artifact.startsWith("securejarhandler-") || artifact.startsWith("bootstraplauncher-")
                || artifact.startsWith("mixin-") || artifact.startsWith("mixinextras-")
                || artifact.startsWith("alicemod-");
    }

    /** Seals the selected entity's owning JAR and begins erasure of every loaded entity from it. */
    public static int sealFromSelectedEntity(ServerLevel origin, Entity selected, UUID attackerId) {
        if (origin == null || selected == null || attackerId == null || selected.isRemoved()
                || selected instanceof Player || isOwnAliceModule(selected)
                || NamelessAegisProtection.isDeathProtected(selected)) return 0;
        String sourceJar = sourceJarOf(selected.getClass());
        if (isProtectedCoreSource(sourceJar)) {
            AliceMOD.LOGGER.warn("Digital Severance Blade refused a protected runtime/core source: {}", sourceJar);
            return 0;
        }
        String namespace = "";
        try {
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(selected.getType());
            if (key != null) namespace = key.getNamespace();
        } catch (Throwable ignored) { }
        if (sourceJar == null || sourceJar.isBlank() || !isAllowedNamespace(namespace)) return 0;
        return sealModule(origin, sourceJar, namespace, selected.getClass().getName(), attackerId);
    }

    /**
     * World-wide Digital Severance mode. It first snapshots ownership from every already-loaded
     * dimension, then seals each discoverable foreign JAR. It never scans arbitrary heap objects
     * or guesses ownership from class similarity: non-Entity managers must register an adapter.
     */
    public static int sealAllLoadedModules(ServerLevel origin, UUID attackerId) {
        if (origin == null || attackerId == null || origin.getServer() == null) return 0;
        record ModuleOwner(String sourceJar, String namespace, String selectedClass) { }
        java.util.LinkedHashMap<String, ModuleOwner> discovered = new java.util.LinkedHashMap<>();
        int inspectedEntities = 0;
        for (ServerLevel dimension : origin.getServer().getAllLevels()) {
            for (Entity candidate : dimension.getAllEntities()) {
                if (++inspectedEntities > MAX_WORLD_ENTITY_INSPECTION) break;
                if (candidate == null || candidate.isRemoved() || candidate instanceof Player
                        || isOwnAliceModule(candidate) || NamelessAegisProtection.isDeathProtected(candidate)
                        || PrincessCombat.isFriendlyActor(attackerId, candidate)) continue;
                String jar = sourceJarOf(candidate.getClass());
                if (isProtectedCoreSource(jar)) continue;
                String namespace = "";
                try {
                    var key = BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType());
                    if (key != null) namespace = key.getNamespace();
                } catch (Throwable ignored) { }
                if (jar == null || jar.isBlank() || !isAllowedNamespace(namespace)) continue;
                discovered.putIfAbsent(jar, new ModuleOwner(jar, namespace, candidate.getClass().getName()));
                if (discovered.size() >= MAX_WORLD_MODULES) break;
            }
            if (inspectedEntities > MAX_WORLD_ENTITY_INSPECTION || discovered.size() >= MAX_WORLD_MODULES) break;

            // Explicit adapters are the only supported discovery path for manager-owned actors,
            // render-only supervisors, HUD records, and other non-Entity representations.
            for (SovereignManagedTargetAdapter adapter : SovereignManagedTargetRegistry.snapshot()) {
                if (discovered.size() >= MAX_WORLD_MODULES) break;
                try {
                    var targets = adapter.findTargets(dimension, Vec3.ZERO, Double.MAX_VALUE);
                    if (targets == null) continue;
                    for (SovereignManagedTargetAdapter.Target target : targets) {
                        if (discovered.size() >= MAX_WORLD_MODULES) break;
                        if (target == null || target.instance() == null
                                || target.instance() instanceof Entity || !target.canBeErased(attackerId)) continue;
                        String jar = adapter.ownerSourceJar(target);
                        String namespace = adapter.ownerNamespace();
                        if (isProtectedCoreSource(jar) || jar == null || jar.isBlank()
                                || !isAllowedNamespace(namespace)) continue;
                        discovered.putIfAbsent(jar, new ModuleOwner(jar, namespace,
                                target.instance().getClass().getName()));
                    }
                } catch (Throwable failure) {
                    AliceMOD.LOGGER.warn("Digital Severance world discovery adapter {} failed: {}",
                            adapter.adapterId(), failure.toString());
                }
            }
        }
        int affected = 0;
        for (ModuleOwner owner : discovered.values()) {
            try {
                affected += Math.max(0, sealModule(origin, owner.sourceJar(), owner.namespace(),
                        owner.selectedClass(), attackerId));
            } catch (Throwable failure) {
                AliceMOD.LOGGER.error("Digital Severance could not seal discovered module {}",
                        owner.sourceJar(), failure);
            }
        }
        AliceMOD.LOGGER.warn("Digital Severance world mode discoveredModules={} inspectedEntities={} affectedInstances={}",
                discovered.size(), inspectedEntities, affected);
        return affected;
    }

    /** A direct-ray selection for an actor owned by a registered non-Entity manager. */
    public static int sealFromManagedTarget(ServerLevel origin, SovereignManagedTargetAdapter adapter,
                                            SovereignManagedTargetAdapter.Target selected, UUID attackerId) {
        if (origin == null || adapter == null || selected == null || selected.instance() == null
                || attackerId == null || !selected.canBeErased(attackerId)) return 0;
        String sourceJar = adapter.ownerSourceJar(selected);
        String namespace = adapter.ownerNamespace();
        if (isProtectedCoreSource(sourceJar) || !isAllowedNamespace(namespace)) return 0;
        String className = selected.instance().getClass().getName();
        return sealModule(origin, sourceJar, namespace, className, attackerId);
    }

    private static boolean isAllowedNamespace(String namespace) {
        // A source JAR is the primary owner identity. An unregistered/custom EntityType may
        // have no registry namespace, but remains safely targetable by its exact JAR.
        if (namespace == null || namespace.isBlank()) return true;
        return !"minecraft".equals(namespace) && !"forge".equals(namespace)
                && !AliceMOD.MODID.equals(namespace)
                && net.minecraft.resources.ResourceLocation.tryParse(namespace + ":module") != null;
    }

    private static int sealModule(ServerLevel origin, String sourceJar, String namespace,
                                  String selectedClass, UUID attackerId) {
        if (origin == null || origin.getServer() == null || sourceJar == null || sourceJar.isBlank()) return 0;
        String sealedNamespace = namespace == null ? "" : namespace;
        SovereignModuleIsolationSavedData ledger = SovereignModuleIsolationSavedData.get(origin);
        boolean firstSeal = ledger.seal(sourceJar, sealedNamespace, selectedClass);
        // Republish even an existing lock so clients joining late receive the module tombstone.
        NetworkHandler.broadcastSovereignModuleIsolation(sourceJar, sealedNamespace);
        for (ModuleAdapter adapter : ADAPTERS) {
            try { adapter.sealModule(sourceJar, sealedNamespace); }
            catch (Throwable failure) {
                AliceMOD.LOGGER.warn("Module adapter {} failed to seal {}: {}",
                        adapter.adapterId(), sourceJar, failure.toString());
            }
        }

        int started = 0;
        int inspected = 0;
        for (ServerLevel dimension : origin.getServer().getAllLevels()) {
            for (Entity candidate : dimension.getAllEntities()) {
                if (++inspected > MAX_ENTITY_PURGE) break;
                if (candidate == null || candidate.isRemoved() || candidate instanceof Player
                        || isOwnAliceModule(candidate) || NamelessAegisProtection.isDeathProtected(candidate)) continue;
                String candidateJar = sourceJarOf(candidate.getClass());
                String candidateNamespace = "";
                try {
                    var key = BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType());
                    if (key != null) candidateNamespace = key.getNamespace();
                } catch (Throwable ignored) { }
                if (!sourceJar.equals(candidateJar)
                        && (sealedNamespace.isBlank() || !sealedNamespace.equals(candidateNamespace))) continue;
                boolean began = SovereignDigitalErasureService.begin(
                        dimension, candidate, attackerId, dimension.getGameTime());
                if (began) started++;
            }
            int managedRemaining = Math.max(0, MAX_ENTITY_PURGE - started);
            if (managedRemaining > 0) {
                started += SovereignManagedErasureService.beginModuleTargets(
                        dimension, sourceJar, sealedNamespace, attackerId, managedRemaining);
            }
            for (ModuleAdapter adapter : ADAPTERS) {
                try { started += Math.max(0, adapter.removeModule(dimension, sourceJar, sealedNamespace, attackerId)); }
                catch (Throwable failure) {
                    AliceMOD.LOGGER.warn("Module adapter {} failed to purge {}: {}",
                            adapter.adapterId(), sourceJar, failure.toString());
                }
            }
            if (inspected > MAX_ENTITY_PURGE) break;
        }
        AliceMOD.LOGGER.warn("Digital Severance Blade sealed module JAR namespace={} class={} newlySealed={} erasuresStarted={} scanned={}",
                sealedNamespace, selectedClass, firstSeal, started, inspected);
        // A persistent ingress lock is a successful result even when this module currently
        // has no live Entity/managed actor to purge. Future registrations remain rejected.
        return Math.max(started, firstSeal ? 1 : 0);
    }

    public static boolean isSourceJarSealed(ServerLevel level, String sourceJar) {
        return level != null && SovereignModuleIsolationSavedData.get(level).isSealed(sourceJar);
    }

    public static boolean shouldRejectEntity(ServerLevel level, Entity entity) {
        if (level == null || entity == null || entity instanceof Player || isOwnAliceModule(entity)) return false;
        if (isSourceJarSealed(level, sourceJarOf(entity.getClass()))) return true;
        try {
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            return key != null && SovereignModuleIsolationSavedData.get(level).isNamespaceSealed(key.getNamespace());
        } catch (Throwable ignored) { return false; }
    }

    /** Called by a registered non-Entity adapter at its own creation/registration boundary. */
    public static boolean shouldRejectManagedObject(ServerLevel level, Object instance, String ownerSourceJar,
                                                    String ownerNamespace) {
        if (level == null || instance == null) return false;
        SovereignModuleIsolationSavedData ledger = SovereignModuleIsolationSavedData.get(level);
        return ledger.isSealed(ownerSourceJar) || ledger.isNamespaceSealed(ownerNamespace);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void rejectSealedModuleEntityIngress(EntityJoinLevelEvent event) {
        if (event == null || !(event.getLevel() instanceof ServerLevel level)) return;
        Entity candidate = event.getEntity();
        if (!shouldRejectEntity(level, candidate)) return;
        event.setCanceled(true);
        try { if (!candidate.isAddedToWorld()) SovereignErasureService.eraseLoadedEntity(candidate, null); }
        catch (Throwable ignored) { }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void syncModuleIsolationToPlayer(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        for (var lock : SovereignModuleIsolationSavedData.get(player.serverLevel()).snapshot()) {
            NetworkHandler.sendSovereignModuleIsolation(player, lock.sourceJar(), lock.namespace());
        }
        for (ModuleAdapter adapter : ADAPTERS) {
            for (var lock : SovereignModuleIsolationSavedData.get(player.serverLevel()).snapshot()) {
                try { adapter.syncModule(player, lock.sourceJar(), lock.namespace()); }
                catch (Throwable failure) {
                    AliceMOD.LOGGER.warn("Module adapter {} failed to sync {}: {}",
                            adapter.adapterId(), lock.sourceJar(), failure.toString());
                }
            }
        }
    }
}
