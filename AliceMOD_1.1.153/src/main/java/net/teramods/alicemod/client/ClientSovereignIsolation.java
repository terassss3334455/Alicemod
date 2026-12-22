package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.SovereignIsolationPacket;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Client presentation filters bound only to the exact erased entity instance. */
public final class ClientSovereignIsolation {
    private static final Set<UUID> TARGET_IDS = ConcurrentHashMap.newKeySet();
    private static final Set<String> TARGET_TOKENS = ConcurrentHashMap.newKeySet();
    private static final Set<String> MODULE_SOURCE_JARS = ConcurrentHashMap.newKeySet();
    private static final Set<String> MODULE_SOURCE_ARTIFACTS = ConcurrentHashMap.newKeySet();
    private static final Set<String> MODULE_NAMESPACES = ConcurrentHashMap.newKeySet();
    private ClientSovereignIsolation() { }

    public static void accept(SovereignIsolationPacket packet) {
        if (packet == null) return;
        if (packet.targetId() != null && !isZero(packet.targetId())) {
            TARGET_IDS.add(packet.targetId());
        }
        if (packet.identityToken() != null && !packet.identityToken().isBlank()) TARGET_TOKENS.add(packet.identityToken());
        AliceMOD.LOGGER.debug("Client received exact Sovereign instance tombstone uuid={} type={} class={} source={}",
                packet.targetId(), packet.entityType(), packet.className(), packet.sourceJar());
    }

    public static void acceptModule(String sourceJar, String namespace) {
        if (sourceJar != null && !sourceJar.isBlank()) {
            MODULE_SOURCE_JARS.add(sourceJar);
            String artifact = net.teramods.alicemod.sovereign.SovereignModuleIsolation.sourceJarArtifact(sourceJar);
            if (!artifact.isBlank()) MODULE_SOURCE_ARTIFACTS.add(artifact);
        }
        if (namespace != null && !namespace.isBlank()) MODULE_NAMESPACES.add(namespace);
        // Stop sounds already playing from the selected namespace, not only future starts.
        try {
            var soundManager = net.minecraft.client.Minecraft.getInstance().getSoundManager();
            for (ResourceLocation sound : soundManager.getAvailableSounds()) {
                if (namespace != null && !namespace.isBlank() && namespace.equals(sound.getNamespace())) {
                    soundManager.stop(sound, null);
                }
            }
        } catch (Throwable ignored) { }
        AliceMOD.LOGGER.warn("Client received selected-module presentation gate namespace={} source={}",
                namespace, sourceJar);
    }

    public static boolean suppressSourceClass(Class<?> sourceClass) {
        if (sourceClass == null) return false;
        try {
            String source = net.teramods.alicemod.sovereign.SovereignModuleIsolation.sourceJarOf(sourceClass);
            if (source.isBlank()) return false;
            if (MODULE_SOURCE_JARS.contains(source)) return true;
            String artifact = net.teramods.alicemod.sovereign.SovereignModuleIsolation.sourceJarArtifact(source);
            return !artifact.isBlank() && MODULE_SOURCE_ARTIFACTS.contains(artifact);
        } catch (Throwable ignored) { return false; }
    }

    public static boolean suppressEntity(Entity entity) {
        // A player and all player-facing UI are outside the instance-erasure presentation path.
        if (entity == null || entity instanceof Player) return false;
        if (TARGET_IDS.contains(entity.getUUID()) || suppressSourceClass(entity.getClass())) return true;
        try {
            var typeKey = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (typeKey != null && MODULE_NAMESPACES.contains(typeKey.getNamespace())) return true;
            String token = entity.getPersistentData().getString(
                    net.teramods.alicemod.sovereign.SovereignAggressiveIsolation.IDENTITY_TOKEN_TAG);
            return !token.isBlank() && TARGET_TOKENS.contains(token);
        } catch (Throwable ignored) { return false; }
    }

    public static boolean isManagedIdentitySuppressed(String identityToken) {
        return identityToken != null && !identityToken.isBlank() && TARGET_TOKENS.contains(identityToken);
    }

    public static boolean isExactInstanceSuppressed(UUID entityUuid) {
        return entityUuid != null && TARGET_IDS.contains(entityUuid);
    }

    /** Suppress sounds registered by the explicitly selected module namespace/JAR. */
    public static boolean suppressSound(ResourceLocation soundId, Object soundInstance) {
        if (soundId != null && MODULE_NAMESPACES.contains(soundId.getNamespace())) return true;
        return soundInstance != null && suppressSourceClass(soundInstance.getClass());
    }

    /** Suppress Forge GUI overlays whose owner namespace belongs to a selected module. */
    public static boolean suppressOverlay(ResourceLocation overlayId, Object overlay) {
        if (overlayId != null && MODULE_NAMESPACES.contains(overlayId.getNamespace())) return true;
        return overlay != null && suppressSourceClass(overlay.getClass());
    }

    private static boolean isZero(UUID id) { return id.getMostSignificantBits() == 0L && id.getLeastSignificantBits() == 0L; }

    public static void clear() {
        TARGET_IDS.clear(); TARGET_TOKENS.clear();
        MODULE_SOURCE_JARS.clear(); MODULE_SOURCE_ARTIFACTS.clear(); MODULE_NAMESPACES.clear();
    }
}
