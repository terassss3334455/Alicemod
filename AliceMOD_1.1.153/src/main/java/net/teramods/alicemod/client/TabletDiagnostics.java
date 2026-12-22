package net.teramods.alicemod.client;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.fml.loading.FMLPaths;
import net.teramods.alicemod.config.AliceConfig;
import org.slf4j.Logger;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tablet-only diagnostics. Writes to logs/alicemod-tablet-debug.log and latest.log.
 * No player name, UUID, IP address, or chat contents are recorded.
 */
public final class TabletDiagnostics {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Object LOCK = new Object();
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final long MAX_LOG_BYTES = 4L * 1024L * 1024L;
    private static volatile boolean started;
    private static Path logPath;

    private TabletDiagnostics() {}

    public static boolean isEnabled() {
        try { return AliceConfig.TABLET_DIAGNOSTICS_ENABLED.get(); }
        catch (Throwable configNotReady) { return false; }
    }

    public static void ensureStarted() {
        if (!isEnabled() || started) return;
        synchronized (LOCK) {
            if (started) return;
            try {
                Path gameDir = FMLPaths.GAMEDIR.get();
                Path logs = gameDir.resolve("logs");
                Files.createDirectories(logs);
                logPath = logs.resolve("alicemod-tablet-debug.log");
                if (Files.exists(logPath) && Files.size(logPath) > MAX_LOG_BYTES) {
                    Files.writeString(logPath, "", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                }
                started = true;
            } catch (Throwable error) {
                LOGGER.error("[AliceTabletDiag] Could not initialize dedicated log file", error);
                started = true;
            }
        }
        Minecraft mc = Minecraft.getInstance();
        log("BOOT", "diagnostics initialized; " + environment(mc, mc.screen));
        log("LOG_PATH", logPath == null ? "unavailable; see latest.log" : logPath.toAbsolutePath().toString());
    }

    public static void log(String stage, String detail) {
        if (!isEnabled()) return;
        String line = String.format("[%06d][%s][%s] %s%n", SEQUENCE.incrementAndGet(), Instant.now(), safe(stage), safe(detail));
        LOGGER.info("[AliceTabletDiag] {} {}", stage, detail);
        synchronized (LOCK) {
            try {
                if (!started) {
                    Path logs = FMLPaths.GAMEDIR.get().resolve("logs");
                    Files.createDirectories(logs);
                    logPath = logs.resolve("alicemod-tablet-debug.log");
                    started = true;
                }
                if (logPath != null) {
                    if (Files.exists(logPath) && Files.size(logPath) > MAX_LOG_BYTES) {
                        Files.writeString(logPath, "", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                    }
                    Files.writeString(logPath, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                }
            } catch (Throwable error) {
                LOGGER.error("[AliceTabletDiag] Failed writing dedicated log", error);
            }
        }
    }

    public static void error(String stage, String detail, Throwable error) {
        if (!isEnabled()) return;
        log(stage, detail + " exception=" + error.getClass().getName() + ": " + error.getMessage());
        StringWriter buffer = new StringWriter();
        error.printStackTrace(new PrintWriter(buffer));
        writeRaw("--- STACKTRACE " + stage + " ---\n" + buffer + "--- END STACKTRACE ---\n");
        LOGGER.error("[AliceTabletDiag] {} {}", stage, detail, error);
    }

    private static void writeRaw(String value) {
        if (!isEnabled()) return;
        synchronized (LOCK) {
            try {
                if (logPath != null) Files.writeString(logPath, value, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (Throwable error) {
                LOGGER.error("[AliceTabletDiag] Failed writing stacktrace", error);
            }
        }
    }

    public static String environment(Minecraft mc, Screen screen) {
        String window = "window=unavailable";
        try {
            if (mc != null && mc.getWindow() != null) {
                var w = mc.getWindow();
                window = "window=" + w.getWidth() + "x" + w.getHeight()
                        + " gui=" + w.getGuiScaledWidth() + "x" + w.getGuiScaledHeight()
                        + " scale=" + w.getGuiScale();
            }
        } catch (Throwable ignored) {}
        String dimensions = screen == null ? "screen=null" : "screen=" + screen.getClass().getName()
                + " size=" + screen.width + "x" + screen.height
                + " instance=" + Integer.toHexString(System.identityHashCode(screen));
        String menu = "menu=unavailable";
        try {
            if (mc != null && mc.player != null && mc.player.containerMenu != null) {
                menu = "menu=" + mc.player.containerMenu.getClass().getName()
                        + " id=" + mc.player.containerMenu.containerId
                        + " slots=" + mc.player.containerMenu.slots.size();
            }
        } catch (Throwable ignored) {}
        return dimensions + " " + window + " " + menu;
    }

    private static String safe(String text) {
        if (text == null) return "null";
        return text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
    }
}
