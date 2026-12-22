package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.item.DigitalSeveranceBladeItem;
import net.teramods.alicemod.item.NamelessSovereignBladeItem;

import java.net.URL;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Experimental per-player/per-owned-instance foreign-JAR impact gate. It denies attributable
 * direct mutations to Aegis wearers and AliceMOD-owned actors, remembering the caller JAR only
 * for that exact identity for the current session. It never disables/unloads a JAR globally
 * and never suppresses player rendering, HUD, overlays, or UI.
 *
 * Bytecode already injected by a Mixin/JavaAgent cannot always be attributed to its source
 * JAR at runtime; only calls with an attributable external stack frame are covered.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NamelessAegisForeignJarGate {
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    // CodeSource and the infrastructure/foreign classification are immutable for a loaded class.
    // Cache the complete classification, including negative results, so hot Entity movement
    // hooks do not repeatedly parse package names and ProtectionDomain URLs for the same frames.
    private static final ClassValue<String> CALLER_FOREIGN_JAR_CACHE = new ClassValue<>() {
        @Override protected String computeValue(Class<?> type) {
            if (isInfrastructure(type.getName())) return "";
            String source = resolveJar(type);
            return source.isBlank() || isOwnOrRuntimeJar(source) ? "" : source;
        }
    };
    private static final ConcurrentHashMap<UUID, Set<String>> BLOCKED_BY_PLAYER = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, Set<String>> BLOCKED_BY_ENTITY = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Set<String>> BLOCKED_MANAGED_ACTORS = new ConcurrentHashMap<>();
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<Boolean> RESOLVING = ThreadLocal.withInitial(() -> false);

    private NamelessAegisForeignJarGate() { }

    public static boolean shouldBlock(Player player, String operation) {
        if (player == null) return false;
        String immediateForeignJar = CALLER_FOREIGN_JAR_CACHE.get(WALKER.getCallerClass());
        return shouldBlockPlayer(player, operation, immediateForeignJar);
    }

    /** Direct foreign-JAR mutation gate for a player actively wielding either sovereign sword. */
    private static boolean isHoldingSovereignWeapon(Player player) {
        if (player == null) return false;
        try {
            return player.getMainHandItem().getItem() instanceof DigitalSeveranceBladeItem
                    || player.getOffhandItem().getItem() instanceof DigitalSeveranceBladeItem
                    || player.getMainHandItem().getItem() instanceof NamelessSovereignBladeItem
                    || player.getOffhandItem().getItem() instanceof NamelessSovereignBladeItem;
        } catch (NullPointerException inventoryNotInitializedYet) {
            // Player#getMainHandItem/getOffhandItem dereferences Inventory. During
            // Entity's superclass constructor that field is still null.
            return false;
        }
    }

    /** Per-instance protection for AliceMOD-owned world entities and the independent Princess projection. */
    public static boolean shouldBlockEntityMutation(Entity entity, String operation) {
        if (entity == null) return false;
        String immediateForeignJar = CALLER_FOREIGN_JAR_CACHE.get(WALKER.getCallerClass());
        if (entity instanceof Player player) return shouldBlockPlayer(player, operation, immediateForeignJar);
        if (!isAliceOwnedEntity(entity)) return false;
        return blockForIdentity(entity.getUUID(), BLOCKED_BY_ENTITY, "alicemod-entity", operation, immediateForeignJar);
    }

    /** Integration hook for AliceMOD-owned objects that have no Minecraft Entity/UUID. */
    public static boolean shouldBlockManagedActorMutation(Object instance, String stableKey,
                                                          String ownerModId, String operation) {
        if (instance == null || ownerModId == null || !ownerModId.equalsIgnoreCase("alicemod")) return false;
        String identity = stableKey == null || stableKey.isBlank()
                ? "alicemod-managed:" + instance.getClass().getName() + "@" + System.identityHashCode(instance)
                : "alicemod-managed:" + stableKey;
        String immediateForeignJar = CALLER_FOREIGN_JAR_CACHE.get(WALKER.getCallerClass());
        return blockForIdentityString(identity, BLOCKED_MANAGED_ACTORS, operation, immediateForeignJar);
    }

    private static boolean shouldBlockPlayer(Player player, String operation, String immediateForeignJar) {
        if (player == null) return false;
        try {
            if (player.level().isClientSide) return false;
            boolean sessionProtected = NamelessAegisProtection.isSessionProtected(player);
            boolean wieldingSovereignWeapon = !sessionProtected && isHoldingSovereignWeapon(player);
            if (!sessionProtected && !wieldingSovereignWeapon) return false;
            String scope = sessionProtected ? "protected-player" : "sovereign-weapon-wielder";
            return blockForIdentity(player.getUUID(), BLOCKED_BY_PLAYER, scope, operation, immediateForeignJar);
        } catch (NullPointerException inventoryNotInitializedYet) {
            return false;
        }
    }

    private static boolean isAliceOwnedEntity(Entity entity) {
        try {
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (key != null && "alicemod".equals(key.getNamespace())) return true;
        } catch (Throwable ignored) { }
        String name = entity.getClass().getName();
        return name.startsWith("net.teramods.alicemod.")
                || NamelessPrincessDomain.contains(entity);
    }

    private static boolean blockForIdentity(UUID identity, ConcurrentHashMap<UUID, Set<String>> store,
                                             String label, String operation, String immediateForeignJar) {
        if (identity == null || RESOLVING.get()) return false;
        RESOLVING.set(true);
        try {
            String jar = immediateForeignJar;
            if (jar.isBlank()) {
                long attributionStarted = net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.beginSubsystemTiming();
                try { jar = callingForeignJar(); }
                finally {
                    net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.endSubsystemTiming(
                            net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.Subsystem.AEGIS_CALLER_SCAN,
                            attributionStarted, 1L);
                }
            }
            if (jar.isBlank()) return false;
            // The caller-JAR decision is the protection itself. The per-identity maps are
            // observation-only; do not allocate or grow them when diagnostics are disabled.
            if (!isAttributionDiagnosticsEnabled()) return true;
            Set<String> jars = store.computeIfAbsent(identity, ignored -> ConcurrentHashMap.newKeySet());
            boolean first = jars.add(jar);
            if (first) report(identity.toString(), jar, label, operation, true);
            return true;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("Foreign-JAR attribution failed closed for {}: {}", identity, failure.toString());
            return false;
        } finally { RESOLVING.remove(); }
    }

    private static boolean blockForIdentityString(String identity, ConcurrentHashMap<String, Set<String>> store,
                                                  String operation, String immediateForeignJar) {
        if (identity == null || identity.isBlank() || RESOLVING.get()) return false;
        RESOLVING.set(true);
        try {
            String jar = immediateForeignJar;
            if (jar.isBlank()) {
                long attributionStarted = net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.beginSubsystemTiming();
                try { jar = callingForeignJar(); }
                finally {
                    net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.endSubsystemTiming(
                            net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics.Subsystem.AEGIS_CALLER_SCAN,
                            attributionStarted, 1L);
                }
            }
            if (jar.isBlank()) return false;
            if (!isAttributionDiagnosticsEnabled()) return true;
            Set<String> jars = store.computeIfAbsent(identity, ignored -> ConcurrentHashMap.newKeySet());
            boolean first = jars.add(jar);
            if (first) report(identity, jar, "managed-actor", operation, true);
            return true;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("Foreign-JAR attribution failed closed for managed actor {}: {}", identity, failure.toString());
            return false;
        } finally { RESOLVING.remove(); }
    }

    private static boolean isAttributionDiagnosticsEnabled() {
        try { return AliceConfig.AEGIS_ATTRIBUTION_DIAGNOSTICS_ENABLED.get(); }
        catch (Throwable unavailableConfig) { return false; }
    }

    private static void report(String identity, String jar, String label, String operation, boolean first) {
        String reportKey = identity + "|" + jar;
        if (first && REPORTED.add(reportKey)) {
            AliceMOD.LOGGER.warn("Nameless Aegis blocked foreign JAR impact: identity={} scope={} jar={} firstOperation={}",
                    identity, label, jar, operation == null ? "unknown" : operation);
        }
    }

    public static int blockedJarCount(Player player) {
        if (player == null) return 0;
        Set<String> values = BLOCKED_BY_PLAYER.get(player.getUUID());
        return values == null ? 0 : values.size();
    }

    /**
     * True only when the current call stack contains an attributable non-AliceMOD,
     * non-Minecraft/Forge JAR caller. It does not claim to identify bytecode injected
     * directly into vanilla methods by a Mixin or JavaAgent.
     */
    public static boolean hasAttributableForeignCaller() {
        return !callingForeignJar().isBlank();
    }

    private static String callingForeignJar() {
        return WALKER.walk(frames -> {
            var iterator = frames.iterator();
            while (iterator.hasNext()) {
                Class<?> caller = iterator.next().getDeclaringClass();
                String foreignJar = CALLER_FOREIGN_JAR_CACHE.get(caller);
                if (!foreignJar.isBlank()) return foreignJar;
            }
            return "";
        });
    }

    private static boolean isInfrastructure(String name) {
        return name.startsWith("net.teramods.alicemod.")
                || name.startsWith("net.minecraft.")
                || name.startsWith("net.minecraftforge.")
                || name.startsWith("cpw.mods.")
                || name.startsWith("org.spongepowered.")
                || name.startsWith("org.objectweb.asm.")
                || name.startsWith("java.")
                || name.startsWith("javax.")
                || name.startsWith("jdk.")
                || name.startsWith("sun.")
                || name.startsWith("com.mojang.")
                || name.startsWith("com.google.")
                || name.startsWith("io.netty.")
                || name.startsWith("it.unimi.dsi.fastutil.")
                || name.startsWith("org.apache.commons.")
                || name.startsWith("org.apache.logging.")
                || name.startsWith("com.fasterxml.");
    }

    private static String resolveJar(Class<?> type) {
        try {
            ProtectionDomain domain = type.getProtectionDomain();
            CodeSource source = domain == null ? null : domain.getCodeSource();
            URL location = source == null ? null : source.getLocation();
            if (location == null) return "";
            String value = location.toExternalForm();
            String lower = value.toLowerCase(Locale.ROOT);
            int jar = lower.indexOf(".jar");
            int zip = lower.indexOf(".zip");
            int end = jar >= 0 ? jar + 4 : (zip >= 0 ? zip + 4 : -1);
            return end > 0 ? value.substring(0, end) : "";
        } catch (Throwable ignored) { return ""; }
    }

    private static boolean isOwnOrRuntimeJar(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("alicemod") || lower.contains("client-1.20.1")
                || lower.contains("forge-1.20.1") || lower.contains("fmlcore")
                || lower.contains("fmlloader") || lower.contains("eventbus-");
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        BLOCKED_BY_PLAYER.clear();
        BLOCKED_BY_ENTITY.clear();
        BLOCKED_MANAGED_ACTORS.clear();
        net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate.clearSession();
        REPORTED.clear();
    }
}
