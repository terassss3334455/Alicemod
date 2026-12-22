package net.teramods.alicemod.sovereign.actor;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.CommandNode;
import net.teramods.alicemod.AliceMOD;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.server.ServerLifecycleHooks;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.spongepowered.asm.mixin.MixinEnvironment;

import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

/**
 * Fail-closed ingress guard for the AliceMOD-owned Princess Actor runtime.
 *
 * Trust is based on exact CodeSource identity of the loaded AliceMOD artifact (or the
 * same AliceMOD development output), not whether a caller happens to live under a
 * directory named .minecraft, mods, or any other path prefix. A foreign JAR in the
 * Minecraft instance therefore remains foreign regardless of where it is installed.
 * This protects AliceMOD's own public mutation entrypoints; it does not attempt to
 * disable other mods, Java agents, class loaders, or JVM instrumentation globally.
 */
public final class SovereignActorIngressGate {
    private static final Class<?> ANCHOR = SovereignActorIngressGate.class;
    private static final StackWalker CALLER_WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final String UNKNOWN_SOURCE = "<unknown-code-source>";
    /**
     * CodeSource resolution can involve ModLauncher union URLs and filesystem canonicalization.
     * Cache the resolved identity once per loaded class; the trust rule remains exact-artifact
     * equality, but no longer repeats ProtectionDomain/URI/real-path work for every tick hook.
     */
    private static final ClassValue<String> SOURCE_KEYS = new ClassValue<>() {
        @Override protected String computeValue(Class<?> type) { return codeSourceKey(type); }
    };
    private static final String ALICE_SOURCE_KEY = SOURCE_KEYS.get(ANCHOR);
    private static final Set<String> FRAMEWORK_SOURCE_KEYS = createFrameworkSourceKeys();
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    /*
     * The Companion is a separate Forge MOD, so its code source is intentionally not
     * treated as AliceMOD-owned. It receives only a short, thread-bound capability for
     * the single synchronous Princess summon bridge. No general Companion-JAR allowlist
     * is granted; UECS, Divine Aegis, player-actor, attack, persistence and archive APIs
     * remain protected by the ordinary foreign-caller rule.
     */
    private static final String COMPANION_ANCHOR_NAME =
            "net.teramods.alicemod.companion.AliceModCompanionMod";
    private static final String COMPANION_NETWORK_NAME =
            "net.teramods.alicemod.companion.network.CompanionGuardianNetwork";
    private static volatile Class<?> companionAnchor;
    private static volatile String companionSourceKey = UNKNOWN_SOURCE;
    private static final ThreadLocal<CompanionSummonPermit> COMPANION_SUMMON_PERMIT = new ThreadLocal<>();
    private static final Set<String> COMPANION_SUMMON_OPERATIONS = Set.of(
            // The bridge may enter only the canonical, server-thread summon transaction.
            "nameless-princess-authority|NamelessPrincessAuthority.establishDetailed",
            "nameless-princess-summon|beginPrincessSummon",
            "nameless-princess-presence-state|PrincessPresenceSavedData.establish",
            "nameless-princess-presence-state|establish",
            "nameless-princess-presence-state|PrincessPresenceSavedData.restoreFromExternalActor",
            // These are the narrowly required reads/writes used by the existing Actor mirror.
            "nameless-princess-actor|ensureRunningInline",
            "nameless-princess-actor|snapshot",
            "nameless-princess-actor|drainCommands",
            "nameless-princess-actor|publish",
            "nameless-princess-actor|runtimeClock",
            "nameless-princess-actor|persistNow",
            "nameless-princess-actor|isRunning",
            "nameless-princess-actor|isInlineMode"
    );
    private static final long COMPANION_PERMIT_MAX_NANOS = 10_000_000_000L;

    private SovereignActorIngressGate() { }

    public static boolean shouldBlock(String actorId, String operation) {
        Class<?> foreign = firstForeignCaller();
        if (foreign == null) return false;
        if (isAllowedCompanionSummonCall(foreign, actorId, operation)) return false;
        String key = foreign.getName() + '#' + String.valueOf(operation);
        if (REPORTED.add(key)) {
            AliceMOD.LOGGER.warn("[SOVEREIGN_INGRESS] blocked external mutation actor={} operation={} caller={} source={}",
                    actorId, operation, foreign.getName(), sourceLabel(foreign));
        }
        return true;
    }

    /** Exact artifact identity check shared by client-side UI ingress guards. */
    public static boolean isAliceModClass(Class<?> type) {
        if (type == null) return false;
        // A null/unreadable CodeSource is not trusted. Never infer ownership from a
        // package-name or parent-directory substring.
        String key = SOURCE_KEYS.get(type);
        return !UNKNOWN_SOURCE.equals(ALICE_SOURCE_KEY) && ALICE_SOURCE_KEY.equals(key);
    }

    /**
     * Clear the per-session diagnostic de-duplication set. This does not grant trust,
     * alter the CodeSource policy, or reset any persisted Actor/Princess state.
     */
    public static void clearSession() {
        if (shouldBlock("actor-ingress", "clearSession")) return;
        REPORTED.clear();
    }


    /**
     * Called once by the separately-loaded Companion MOD during its own constructor.
     * Registration succeeds only when that exact class is the direct foreign caller and
     * its loaded CodeSource identifies the expected Companion artifact/development output.
     */
    public static synchronized boolean registerCompanionAnchor(Class<?> anchor) {
        Class<?> caller = firstForeignCaller();
        if (anchor == null || caller != anchor || !COMPANION_ANCHOR_NAME.equals(anchor.getName())) {
            AliceMOD.LOGGER.error("[SOVEREIGN_INGRESS] rejected Companion anchor registration: caller={} anchor={}",
                    caller == null ? "<none>" : caller.getName(), anchor == null ? "<null>" : anchor.getName());
            return false;
        }
        String key = SOURCE_KEYS.get(anchor);
        String label = sourceLabel(anchor);
        boolean expectedArtifact = label.contains("alicemod-companion-")
                || label.replace('\\', '/').contains("/companion/build/classes/java/main/");
        if (UNKNOWN_SOURCE.equals(key) || key.equals(ALICE_SOURCE_KEY) || !expectedArtifact) {
            AliceMOD.LOGGER.error("[SOVEREIGN_INGRESS] rejected Companion anchor with unexpected CodeSource: {}", label);
            return false;
        }
        if (companionAnchor != null) {
            boolean same = companionAnchor == anchor && key.equals(companionSourceKey);
            if (!same) AliceMOD.LOGGER.error("[SOVEREIGN_INGRESS] rejected attempt to replace the registered Companion anchor");
            return same;
        }
        companionAnchor = anchor;
        companionSourceKey = key;
        AliceMOD.LOGGER.info("[SOVEREIGN_INGRESS] exact in-process Companion artifact registered for scoped Princess summon ingress: {}", label);
        return true;
    }

    /**
     * Open a narrow, synchronous summon capability. The direct caller must be the
     * registered Companion network class, the player must belong to the current
     * authoritative server thread, and the permit is bound to that player/request pair.
     */
    public static CompanionSummonPermit openCompanionSummonPermit(ServerPlayer player, UUID requestId) {
        if (player == null || requestId == null) return null;
        Class<?> caller = firstForeignCaller();
        Class<?> registeredAnchor = companionAnchor;
        String registeredKey = companionSourceKey;
        if (registeredAnchor == null || UNKNOWN_SOURCE.equals(registeredKey)
                || !isCompanionNetworkClass(caller)
                || !registeredKey.equals(SOURCE_KEYS.get(caller))
                || !registeredKey.equals(SOURCE_KEYS.get(registeredAnchor))) {
            AliceMOD.LOGGER.warn("[SOVEREIGN_INGRESS] Companion summon permit refused: caller={} registered={}",
                    caller == null ? "<none>" : caller.getName(), registeredAnchor == null ? "false" : "true");
            return null;
        }
        MinecraftServer server = player.getServer();
        if (server == null || !server.isSameThread() || COMPANION_SUMMON_PERMIT.get() != null) return null;
        CompanionSummonPermit permit = new CompanionSummonPermit(server, player.getUUID(), requestId,
                caller, registeredKey, Thread.currentThread(), System.nanoTime() + COMPANION_PERMIT_MAX_NANOS);
        COMPANION_SUMMON_PERMIT.set(permit);
        return permit;
    }

    private static boolean isAllowedCompanionSummonCall(Class<?> foreign, String actorId, String operation) {
        CompanionSummonPermit permit = COMPANION_SUMMON_PERMIT.get();
        if (permit == null || !permit.isValid(foreign)) return false;
        return COMPANION_SUMMON_OPERATIONS.contains(String.valueOf(actorId) + "|" + String.valueOf(operation));
    }

    private static boolean isCompanionNetworkClass(Class<?> type) {
        if (type == null) return false;
        String name = type.getName();
        // Also accept compiler-generated lambda/nested packet classes originating from
        // the exact same registered network class and CodeSource.
        return name.equals(COMPANION_NETWORK_NAME) || name.startsWith(COMPANION_NETWORK_NAME + "$");
    }

    /** Single-use, thread-confined permit. It cannot be transferred to tasks or other threads. */
    public static final class CompanionSummonPermit implements AutoCloseable {
        private final MinecraftServer server;
        private final UUID playerId;
        private final UUID requestId;
        private final Class<?> callerClass;
        private final String sourceKey;
        private final Thread ownerThread;
        private final long expiresAtNanos;
        private boolean closed;

        private CompanionSummonPermit(MinecraftServer server, UUID playerId, UUID requestId,
                                      Class<?> callerClass, String sourceKey,
                                      Thread ownerThread, long expiresAtNanos) {
            this.server = server;
            this.playerId = playerId;
            this.requestId = requestId;
            this.callerClass = callerClass;
            this.sourceKey = sourceKey;
            this.ownerThread = ownerThread;
            this.expiresAtNanos = expiresAtNanos;
        }

        private boolean isValid(Class<?> foreign) {
            return !closed && Thread.currentThread() == ownerThread
                    && server != null && server.isSameThread()
                    && System.nanoTime() <= expiresAtNanos
                    && foreign == callerClass
                    && isCompanionNetworkClass(foreign)
                    && sourceKey.equals(SOURCE_KEYS.get(foreign))
                    && companionAnchor != null && sourceKey.equals(companionSourceKey);
        }

        public boolean isBoundTo(ServerPlayer player, UUID expectedRequestId) {
            return !closed && player != null && player.getUUID().equals(playerId)
                    && player.getServer() == server && server.isSameThread()
                    && requestId.equals(expectedRequestId) && Thread.currentThread() == ownerThread;
        }

        @Override public void close() {
            if (Thread.currentThread() != ownerThread) {
                AliceMOD.LOGGER.error("[SOVEREIGN_INGRESS] Companion summon permit close attempted from a different thread");
                return;
            }
            if (!closed) {
                closed = true;
                if (COMPANION_SUMMON_PERMIT.get() == this) COMPANION_SUMMON_PERMIT.remove();
            }
        }
    }

    /** True only when the direct caller chain contains no foreign MOD artifact. */
    public static boolean isAliceModCaller() {
        return firstForeignCaller() == null;
    }

    /** True only for a named class loaded from the exact registered Companion artifact. */
    public static boolean isRegisteredCompanionCaller(String expectedClassName) {
        Class<?> caller = firstForeignCaller();
        return caller != null && expectedClassName != null
                && expectedClassName.equals(caller.getName())
                && companionAnchor != null && !UNKNOWN_SOURCE.equals(companionSourceKey)
                && companionSourceKey.equals(SOURCE_KEYS.get(caller));
    }

    /** Exact same-artifact comparison for trusted framework classes (for example Forge's vanilla HUD overlays). */
    public static boolean isSameArtifact(Class<?> candidate, Class<?> reference) {
        return candidate != null && reference != null && sameCodeSource(candidate, reference);
    }

    private static Class<?> firstForeignCaller() {
        try {
            return CALLER_WALKER.walk(frames ->
                    frames.map(StackWalker.StackFrame::getDeclaringClass)
                            .filter(type -> type != SovereignActorIngressGate.class)
                            .filter(type -> !isFramework(type))
                            .filter(type -> !isAliceModClass(type))
                            .findFirst().orElse(null));
        } catch (Throwable failure) {
            // Inability to identify the caller must not grant an unknown caller authority.
            return UnknownCaller.class;
        }
    }

    private static boolean isFramework(Class<?> type) {
        // Match the same explicit framework artifacts as before, using the cached exact
        // CodeSource key. No package-name, mod-id, or installation-directory trust is added.
        return isPlatformRuntime(type) || FRAMEWORK_SOURCE_KEYS.contains(SOURCE_KEYS.get(type));
    }

    private static Set<String> createFrameworkSourceKeys() {
        Set<String> keys = new LinkedHashSet<>();
        addSourceKey(keys, MinecraftServer.class);
        addSourceKey(keys, ServerLevel.class);
        addSourceKey(keys, ForgeEventFactory.class);
        addSourceKey(keys, ServerLifecycleHooks.class);
        addSourceKey(keys, IEventBus.class);
        addSourceKey(keys, ModList.class);
        addSourceKey(keys, FMLLoader.class);
        // Only the exact Forge artifacts that own the registered packet dispatch path
        // are infrastructure. Package-name trust is deliberately not used here.
        addSourceKey(keys, DistExecutor.class);
        addSourceKey(keys, NetworkEvent.Context.class);
        addSourceKey(keys, NetworkDirection.class);
        addSourceKey(keys, NetworkRegistry.class);
        addSourceKey(keys, PacketDistributor.class);
        addSourceKey(keys, SimpleChannel.class);
        addSourceKey(keys, MixinEnvironment.class);
        addSourceKey(keys, CommandDispatcher.class);
        addSourceKey(keys, CommandContext.class);
        addSourceKey(keys, CommandNode.class);
        addSourceKey(keys, ParseResults.class);
        return Collections.unmodifiableSet(keys);
    }

    private static void addSourceKey(Set<String> keys, Class<?> type) {
        String key = SOURCE_KEYS.get(type);
        if (!UNKNOWN_SOURCE.equals(key)) keys.add(key);
    }

    private static boolean isPlatformRuntime(Class<?> type) {
        String name = type.getName();
        // Java/JDK runtime namespaces are bootstrap/platform-owned. They are not MOD
        // artifacts and are excluded independently of Minecraft instance paths.
        return name.startsWith("java.") || name.startsWith("jdk.") || name.startsWith("sun.");
    }

    private static boolean sameCodeSource(Class<?> first, Class<?> second) {
        if (first == null || second == null) return false;
        String firstKey = SOURCE_KEYS.get(first);
        String secondKey = SOURCE_KEYS.get(second);
        return !UNKNOWN_SOURCE.equals(firstKey) && firstKey.equals(secondKey);
    }

    private static String codeSourceKey(Class<?> type) {
        try {
            CodeSource source = type.getProtectionDomain() == null
                    ? null : type.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) return UNKNOWN_SOURCE;
            URI uri = source.getLocation().toURI().normalize();
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                Path path = Paths.get(uri).toAbsolutePath().normalize();
                try { path = path.toRealPath(); } catch (Exception ignored) { /* stable normalized fallback */ }
                return "file:" + path;
            }
            // ModLauncher commonly exposes nested/union JARs through non-file URLs.
            // Their normalized URI string is a stable exact artifact identity.
            return uri.toASCIIString();
        } catch (Throwable ignored) {
            return UNKNOWN_SOURCE;
        }
    }

    private static String sourceLabel(Class<?> type) {
        try {
            CodeSource source = type.getProtectionDomain() == null ? null : type.getProtectionDomain().getCodeSource();
            return source == null || source.getLocation() == null ? "<unknown>" : source.getLocation().toExternalForm();
        } catch (Throwable ignored) { return "<unavailable>"; }
    }

    private static final class UnknownCaller { }
}
