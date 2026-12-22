package net.teramods.alicemod.runtime;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import net.teramods.alicemod.sovereign.aegis.SovereignAegisNative;
import net.teramods.alicemod.sovereign.SovereignAttackTransactionService;
import net.teramods.alicemod.sovereign.SovereignEntityStateRegistry;
import net.teramods.alicemod.sovereign.SovereignDynamicDamageCompiler;
import net.teramods.alicemod.sovereign.SovereignDamageAdapterRegistry;
import net.teramods.alicemod.sovereign.SovereignErasureAdapterRegistry;

/**
 * AliceMOD's self-contained runtime coordinator.
 *
 * This runtime observes AliceMOD's own lifecycle and server heartbeat.
 * It intentionally does not inspect or rewrite other mods' class files, change
 * their Mixin registrations, or override their protection decisions.
 */
public final class AliceRuntime {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Object LOCK = new Object();
    private static final Path STATUS_FILE = FMLPaths.CONFIGDIR.get()
            .resolve("alicemod").resolve("runtime-state.json");

    private static volatile String phase = "WAITING_FOR_MOD_SETUP";
    private static volatile boolean serverRunning;
    private static volatile int serverTick = -1;
    private static volatile long heartbeatSequence;
    private static volatile String lastUpdated = Instant.now().toString();
    private static volatile MinecraftServer activeServer;

    private AliceRuntime() { }

    /** Earliest normal Forge MOD-layer entry point: AliceMOD's @Mod constructor. */
    public static void onModConstructing() {
        synchronized (LOCK) {
            phase = "MOD_CONSTRUCTING";
            persist("AliceMOD @Mod constructor entered; main JAR startup is active");
        }
    }

    /** Called from the normal Forge MOD lifecycle after AliceMOD has been accepted. */
    public static void markModInitialized() {
        synchronized (LOCK) {
            phase = "MOD_COMMON_SETUP";
            persist("AliceMOD reached FMLCommonSetupEvent");
        }
    }

    public static void onServerStarting(MinecraftServer server) {
        if (server == null) return;
        synchronized (LOCK) {
            activeServer = server;
            serverRunning = true;
            serverTick = server.getTickCount();
            phase = "SERVER_STARTING";
            persist("Integrated/dedicated server starting");
        }
    }

    public static void onServerStarted(MinecraftServer server) {
        if (server == null || server != activeServer) return;
        synchronized (LOCK) {
            serverRunning = true;
            serverTick = server.getTickCount();
            phase = "SERVER_RUNNING";
            heartbeatSequence = 0L;
            persist("Server started; runtime heartbeat armed");
        }
        LOGGER.info("[AliceMOD Runtime] SERVER_RUNNING status={}", getStatusSummary());
    }

    /** A bounded heartbeat: one disk write every 100 server ticks, not every tick. */
    public static void onServerTick(MinecraftServer server) {
        if (server == null || server != activeServer || !serverRunning) return;
        int tick = server.getTickCount();
        if (tick <= 0 || tick % 100 != 0 || tick == serverTick) return;
        synchronized (LOCK) {
            if (server != activeServer || tick == serverTick) return;
            serverTick = tick;
            heartbeatSequence++;
            phase = "SERVER_RUNNING";
            persist("Periodic runtime heartbeat");
        }
    }

    public static void onServerStopping(MinecraftServer server) {
        if (server == null || server != activeServer) return;
        synchronized (LOCK) {
            phase = "SERVER_STOPPING";
            serverRunning = false;
            serverTick = server.getTickCount();
            persist("Server stopping");
        }
    }

    public static void onServerStopped(MinecraftServer server) {
        synchronized (LOCK) {
            if (activeServer != null && server != null && server != activeServer) return;
            phase = "SERVER_STOPPED";
            serverRunning = false;
            if (server != null) serverTick = server.getTickCount();
            activeServer = null;
            persist("Server stopped cleanly");
        }
        LOGGER.info("[AliceMOD Runtime] SERVER_STOPPED heartbeatSequence={}", heartbeatSequence);
    }

    public static String getStatusSummary() {
        return "AliceRuntime phase=" + phase
                + " serverRunning=" + serverRunning
                + " tick=" + serverTick
                + " heartbeat=" + heartbeatSequence
                + " statusFile=config/alicemod/runtime-state.json";
    }

    /** Compact chat report for AliceMOD-owned instrumentation and visible JVM launch flags. */
    public static List<String> getDetailedStatusLines() {
        List<String> lines = new ArrayList<>();
        lines.add("[AliceMOD Runtime] phase=" + phase + " | server=" + (serverRunning ? "ON" : "OFF")
                + " | tick=" + serverTick + " | heartbeat=" + heartbeatSequence);

        lines.add("AliceMOD dynamic Java Agent: REMOVED (no helper JVM or runtime attach path)");

        boolean nativeLoaded = SovereignAegisNative.isLoaded();
        String nativeStatus = SovereignAegisNative.status();
        lines.add("AliceMOD Native/JNI: " + (nativeLoaded ? "ON" : "OFF") + " [" + safeStatus(nativeStatus)
                + (nativeLoaded ? "]" : "; Java fingerprint fallback active]"));

        int declaredAgentFlags = 0;
        try {
            for (String argument : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
                if (argument.startsWith("-javaagent:") || argument.startsWith("-agentlib:")
                        || argument.startsWith("-agentpath:") || argument.startsWith("-Xrun")) {
                    declaredAgentFlags++;
                }
            }
            lines.add("JVM startup Agent flags: " + (declaredAgentFlags == 0 ? "NONE"
                    : "FOUND (" + declaredAgentFlags + "; declaration only, activation unconfirmed)"));
        } catch (Throwable unavailable) {
            lines.add("JVM startup Agent flags: UNKNOWN (runtime arguments unavailable)");
        }
        lines.add("AliceMOD external-JVM process launch: DISABLED (no companion or attach helper is packaged)");
        lines.add("Other JavaAgent runtime states: UNKNOWN (dynamic external Agents have no standard complete JVM inventory)");
        lines.add("External native agents/libraries: UNKNOWN (Java does not expose a reliable global ON/OFF list)");
        lines.add(SovereignAttackTransactionService.statusLine());
        lines.add(SovereignEntityStateRegistry.statusLine());
        lines.add(SovereignDynamicDamageCompiler.statusLine());
        lines.add("Registered public damage adapters: " + SovereignDamageAdapterRegistry.registeredCount());
        lines.add("Registered public erasure adapters: " + SovereignErasureAdapterRegistry.registeredCount());
        return List.copyOf(lines);
    }

    private static String safeStatus(String value) {
        if (value == null || value.isBlank()) return "UNKNOWN";
        String safe = value.replaceAll("[^A-Za-z0-9_:. -]", "?");
        return safe.length() > 96 ? safe.substring(0, 96) : safe;
    }

    private static void persist(String detail) {
        lastUpdated = Instant.now().toString();
        String json = "{\n"
                + "  \"runtime\": \"AliceMOD\",\n"
                + "  \"phase\": \"" + escape(phase) + "\",\n"
                + "  \"serverRunning\": " + serverRunning + ",\n"
                + "  \"serverTick\": " + serverTick + ",\n"
                + "  \"heartbeatSequence\": " + heartbeatSequence + ",\n"
                + "  \"updatedAt\": \"" + escape(lastUpdated) + "\",\n"
                + "  \"detail\": \"" + escape(detail) + "\"\n"
                + "}\n";
        Path temporary = STATUS_FILE.resolveSibling(STATUS_FILE.getFileName() + ".tmp");
        try {
            Files.createDirectories(STATUS_FILE.getParent());
            Files.writeString(temporary, json, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, STATUS_FILE, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, STATUS_FILE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | SecurityException failure) {
            LOGGER.warn("[AliceMOD Runtime] Could not persist runtime status: {}",
                    failure.getClass().getSimpleName());
            try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
        }
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n");
    }
}
