package net.teramods.alicemod.uecs.persistence;

import net.minecraftforge.fml.loading.FMLPaths;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

/** Small crash marker outside world SavedData; it stores session metadata, never gameplay state. */
public final class UecsSessionMarker {
    private static volatile Snapshot snapshot = new Snapshot("none", "none", false, false, 0, 0L, "not-started");
    private static volatile String markerIntegrity = "NOT_READ";
    private static volatile String sessionStartIntegrity = "NOT_READ";
    private static volatile String lastWriteStatus = "NOT_WRITTEN";
    private UecsSessionMarker() { }

    public static synchronized Snapshot beginSession() {
        Properties p = load();
        sessionStartIntegrity = markerIntegrity;
        boolean markerUsable = "VALID".equals(sessionStartIntegrity) || "NEW_FILE".equals(sessionStartIntegrity);
        String previousId = p.getProperty("activeSessionId", "none");
        if (previousId == null || previousId.isBlank()) previousId = p.getProperty("previousSessionId", "none");
        boolean previousClean = !markerUsable || Boolean.parseBoolean(p.getProperty("cleanShutdown", "true"));
        int previousCrashes = markerUsable ? parseInt(p.getProperty("uncleanRestartCount", "0"), 0) : 0;
        int restartCount = previousClean ? 0 : Math.min(1000, previousCrashes + 1);
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        p.setProperty("activeSessionId", id);
        p.setProperty("previousSessionId", previousId);
        p.setProperty("cleanShutdown", "false");
        p.setProperty("shutdownRequested", "false");
        p.setProperty("serverReady", "false");
        p.setProperty("sessionStartedAt", Long.toString(now));
        p.setProperty("uncleanRestartCount", Integer.toString(restartCount));
        p.setProperty("lastCheckpointTick", "0");
        p.setProperty("lastCheckpointStatus", "server-starting");
        boolean written = write(p);
        String markerState = !written ? "marker-write-failed"
                : sessionStartIntegrity.startsWith("CORRUPT") || sessionStartIntegrity.startsWith("UNREADABLE")
                ? "marker-" + sessionStartIntegrity.toLowerCase(java.util.Locale.ROOT) + "-reinitialized"
                : "active";
        snapshot = new Snapshot(id, previousId, markerUsable && !previousClean, false, restartCount, now, markerState);
        return snapshot;
    }

    public static synchronized void markServerReady() {
        Properties p = load();
        p.setProperty("serverReady", "true");
        p.setProperty("lastCheckpointStatus", "server-ready");
        write(p);
        Snapshot s = snapshot;
        snapshot = new Snapshot(s.activeSessionId, s.previousSessionId, s.previousUnclean,
                false, s.uncleanRestartCount, s.startedAtMillis, "server-ready");
    }

    public static synchronized void markStopping(long tick) {
        Properties p = load();
        p.setProperty("shutdownRequested", "true");
        p.setProperty("lastCheckpointTick", Long.toString(Math.max(0L, tick)));
        p.setProperty("lastCheckpointStatus", "server-stopping");
        write(p);
        Snapshot s = snapshot;
        snapshot = new Snapshot(s.activeSessionId, s.previousSessionId, s.previousUnclean,
                true, s.uncleanRestartCount, s.startedAtMillis, "shutdown-requested");
    }

    public static synchronized void checkpoint(long tick, String status) {
        Properties p = load();
        p.setProperty("lastCheckpointTick", Long.toString(Math.max(0L, tick)));
        p.setProperty("lastCheckpointAt", Long.toString(System.currentTimeMillis()));
        p.setProperty("lastCheckpointStatus", clean(status));
        write(p);
    }

    public static synchronized void finishCleanly(long tick) {
        Properties p = load();
        String id = p.getProperty("activeSessionId", snapshot.activeSessionId);
        p.setProperty("previousSessionId", id);
        p.setProperty("activeSessionId", "");
        p.setProperty("cleanShutdown", "true");
        p.setProperty("shutdownRequested", "true");
        p.setProperty("lastCleanShutdownAt", Long.toString(System.currentTimeMillis()));
        p.setProperty("lastCheckpointTick", Long.toString(Math.max(0L, tick)));
        p.setProperty("lastCheckpointStatus", "clean-shutdown");
        p.setProperty("uncleanRestartCount", "0");
        boolean written = write(p);
        Snapshot s = snapshot;
        snapshot = new Snapshot("none", id, false, true, 0, s.startedAtMillis,
                written ? "clean-shutdown" : "clean-marker-write-failed");
    }

    public static Snapshot snapshot() { return snapshot; }
    public static List<String> lines() {
        Snapshot s = snapshot;
        return List.of("activeSession=" + s.activeSessionId,
                "previousSession=" + s.previousSessionId,
                "previousSessionUnclean=" + s.previousUnclean,
                "shutdownRequested=" + s.shutdownRequested,
                "uncleanRestartCount=" + s.uncleanRestartCount,
                "sessionStartedAtEpochMs=" + s.startedAtMillis,
                "markerState=" + s.state,
                "markerIntegrity=" + markerIntegrity,
                "previousMarkerIntegrity=" + sessionStartIntegrity,
                "markerWriteStatus=" + lastWriteStatus,
                "markerFile=config/alicemod/uecs-session.properties",
                "restartLoopWarning=" + (s.uncleanRestartCount >= 3));
    }

    private static Properties load() {
        Properties p = new Properties();
        Path file = file();
        if (!Files.exists(file)) {
            markerIntegrity = "NEW_FILE";
            return p;
        }
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
            if (!p.containsKey("activeSessionId") || !p.containsKey("cleanShutdown")
                    || !p.containsKey("uncleanRestartCount")) {
                markerIntegrity = "CORRUPT_MISSING_REQUIRED_FIELDS";
            } else {
                try {
                    int count = Integer.parseInt(p.getProperty("uncleanRestartCount"));
                    markerIntegrity = count < 0 ? "CORRUPT_INVALID_RESTART_COUNT" : "VALID";
                } catch (NumberFormatException invalidCount) {
                    markerIntegrity = "CORRUPT_INVALID_RESTART_COUNT";
                }
            }
        } catch (IllegalArgumentException malformed) {
            markerIntegrity = "CORRUPT_PROPERTIES_SYNTAX";
        } catch (Throwable unreadable) {
            markerIntegrity = "UNREADABLE_" + unreadable.getClass().getSimpleName();
        }
        return p;
    }
    private static boolean write(Properties p) {
        Path file = file();
        Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            p.setProperty("schemaVersion", "1");
            try (OutputStream out = Files.newOutputStream(tmp)) { p.store(out, "AliceMOD UECS session marker; no gameplay data"); }
            try { Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
            markerIntegrity = "VALID";
            lastWriteStatus = "OK";
            return true;
        } catch (Throwable failure) {
            lastWriteStatus = "FAILED:" + failure.getClass().getSimpleName();
            try { Files.deleteIfExists(tmp); } catch (Throwable ignored) { }
            return false;
        }
    }
    private static Path file() { return FMLPaths.CONFIGDIR.get().resolve("alicemod").resolve("uecs-session.properties"); }
    private static int parseInt(String value, int fallback) { try { return Integer.parseInt(value); } catch (Throwable ignored) { return fallback; } }
    private static String clean(String value) {
        if (value == null || value.isBlank()) return "unknown";
        String text = value.replace('\n', ' ').replace('\r', ' ');
        return text.length() > 180 ? text.substring(0, 180) : text;
    }
    public record Snapshot(String activeSessionId, String previousSessionId, boolean previousUnclean,
                           boolean shutdownRequested, int uncleanRestartCount, long startedAtMillis,
                           String state) { }
}
