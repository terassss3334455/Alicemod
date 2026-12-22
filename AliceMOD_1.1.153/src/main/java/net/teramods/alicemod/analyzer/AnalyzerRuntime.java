package net.teramods.alicemod.analyzer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Isolated, read-only, asynchronous persistence for the Universal Interaction Analyzer. */
public final class AnalyzerRuntime {
    static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Object START_LOCK = new Object();
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    private static final AtomicBoolean SCAN_REQUESTED = new AtomicBoolean(false);
    private static final AtomicLong INTERACTION_COUNT = new AtomicLong();
    private static final AtomicLong DROPPED_COUNT = new AtomicLong();
    private static volatile Path root;
    private static volatile Settings settings = Settings.defaults();
    private static volatile ThreadPoolExecutor writer;

    private AnalyzerRuntime() {}

    public static void start() {
        if (STARTED.get()) return;
        synchronized (START_LOCK) {
            if (STARTED.get()) return;
            try {
                root = FMLPaths.CONFIGDIR.get().resolve("abilitysgorwmod").resolve("interaction_analyzer");
                Files.createDirectories(root);
                settings = Settings.load(root.resolve("config.json"));
                if (!settings.enabled) {
                    STARTED.set(true);
                    return;
                }
                ThreadFactory factory = runnable -> {
                    Thread thread = new Thread(runnable, "AliceMOD-InteractionAnalyzer-Writer");
                    thread.setDaemon(true);
                    thread.setUncaughtExceptionHandler((t, error) ->
                            net.teramods.alicemod.AliceMOD.LOGGER.error("Interaction Analyzer writer stopped unexpectedly", error));
                    return thread;
                };
                writer = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                        new ArrayBlockingQueue<>(settings.maxQueuedRecords), factory,
                        new ThreadPoolExecutor.AbortPolicy());
                STARTED.set(true);
                enqueue(() -> writeIndex());
                net.teramods.alicemod.AliceMOD.LOGGER.info(
                        "AliceMOD Universal Interaction Analyzer enabled (read-only; output={})", root);
            } catch (IOException | RuntimeException | LinkageError failure) {
                STARTED.set(true);
                settings = Settings.disabled();
                net.teramods.alicemod.AliceMOD.LOGGER.error(
                        "AliceMOD Interaction Analyzer could not initialize; gameplay remains unchanged", failure);
            }
        }
    }

    public static boolean isEnabled() {
        return STARTED.get() && settings.enabled && writer != null;
    }

    static Path root() {
        if (root == null) root = FMLPaths.CONFIGDIR.get().resolve("abilitysgorwmod").resolve("interaction_analyzer");
        return root;
    }

    static Settings settings() { return settings; }

    public static void requestStructureScan(net.minecraft.server.MinecraftServer server) {
        if (!isEnabled()) return;
        if (!settings.structureScanOnServerStart) {
            net.teramods.alicemod.AliceMOD.LOGGER.info(
                    "Interaction Analyzer static archive scan is disabled by default; event observation remains active. Set enable_static_mod_scan=true to opt in.");
            return;
        }
        if (!SCAN_REQUESTED.compareAndSet(false, true)) return;
        StructureAnalyzer.scanAllModsAsync(server);
    }

    public static void flushIndex() {
        if (isEnabled()) enqueue(AnalyzerRuntime::writeIndex);
    }

    static void recordInteraction(JsonObject record) {
        if (!isEnabled() || record == null) return;
        enqueue(() -> {
            boolean persisted = appendRotated("interactions", "interactions", record);
            JsonArrayWriter.writeClassifications(record);
            JsonArrayWriter.writeEvidence(record);
            if (persisted && INTERACTION_COUNT.incrementAndGet() % 50L == 0L) writeIndex();
        });
    }

    static void persistModReport(String modId, String version, JsonObject report) {
        if (!isEnabled() || report == null) return;
        enqueue(() -> {
            try {
                Path directory = root().resolve("mods").resolve(safeSegment(modId));
                Files.createDirectories(directory);
                Path output = directory.resolve(safeSegment(version) + ".json");
                writeAtomic(output, GSON.toJson(report));
            } catch (IOException | RuntimeException failure) {
                net.teramods.alicemod.AliceMOD.LOGGER.warn("Interaction Analyzer could not save metadata for {}", modId, failure);
            }
        });
    }

    static void persistScanReport(JsonObject report) {
        if (!isEnabled() || report == null) return;
        enqueue(() -> {
            try {
                Path directory = root().resolve("reports");
                Files.createDirectories(directory);
                writeAtomic(directory.resolve("latest_scan.json"), GSON.toJson(report));
                writeIndex();
            } catch (IOException | RuntimeException failure) {
                net.teramods.alicemod.AliceMOD.LOGGER.warn("Interaction Analyzer could not save scan report", failure);
            }
        });
    }

    static void enqueue(Runnable task) {
        ThreadPoolExecutor current = writer;
        if (current == null || current.isShutdown()) return;
        try {
            current.execute(() -> {
                try { task.run(); }
                catch (Throwable failure) {
                    net.teramods.alicemod.AliceMOD.LOGGER.warn(
                            "Interaction Analyzer background task failed; AliceMOD gameplay is unaffected", failure);
                }
            });
        } catch (RejectedExecutionException full) {
            DROPPED_COUNT.incrementAndGet();
        }
    }

    private static boolean appendRotated(String folder, String prefix, JsonObject value) {
        try {
            Path directory = root().resolve(folder);
            Files.createDirectories(directory);
            Path current = directory.resolve(prefix + ".jsonl");
            long maxBytes = settings.maxFileBytes;
            if (Files.exists(current) && Files.size(current) >= maxBytes) rotate(current, settings.retainedFiles);
            try (BufferedWriter out = Files.newBufferedWriter(current, StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)) {
                out.write(GSON.toJson(value));
                out.newLine();
            }
            return true;
        } catch (IOException | RuntimeException failure) {
            net.teramods.alicemod.AliceMOD.LOGGER.warn("Interaction Analyzer append failed for {}", folder, failure);
            return false;
        }
    }

    private static void rotate(Path current, int retainedFiles) throws IOException {
        Path oldest = current.resolveSibling(current.getFileName() + "." + retainedFiles);
        Files.deleteIfExists(oldest);
        for (int i = retainedFiles - 1; i >= 1; i--) {
            Path from = current.resolveSibling(current.getFileName() + "." + i);
            Path to = current.resolveSibling(current.getFileName() + "." + (i + 1));
            if (Files.exists(from)) Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
        if (Files.exists(current)) {
            Files.move(current, current.resolveSibling(current.getFileName() + ".1"), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void writeIndex() {
        try {
            Path directory = root();
            Files.createDirectories(directory);
            JsonObject index = new JsonObject();
            index.addProperty("schema_version", 1);
            index.addProperty("generated_at", Instant.now().toString());
            index.addProperty("interaction_records_written", INTERACTION_COUNT.get());
            index.addProperty("records_dropped_queue_full", DROPPED_COUNT.get());
            index.addProperty("queue_capacity", settings.maxQueuedRecords);
            index.addProperty("max_file_bytes", settings.maxFileBytes);
            index.addProperty("retained_rotations_per_stream", settings.retainedFiles);
            index.addProperty("read_only", true);
            index.addProperty("static_scan_requested", SCAN_REQUESTED.get());
            writeAtomic(directory.resolve("index.json"), GSON.toJson(index));
        } catch (IOException | RuntimeException failure) {
            net.teramods.alicemod.AliceMOD.LOGGER.warn("Interaction Analyzer index update failed", failure);
        }
    }

    private static void writeAtomic(Path destination, String content) throws IOException {
        Files.createDirectories(destination.getParent());
        Path temp = destination.resolveSibling(destination.getFileName() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static String safeSegment(String value) {
        if (value == null || value.isBlank()) return "unknown";
        String safe = value.replaceAll("[^A-Za-z0-9._-]", "_");
        if (".".equals(safe) || "..".equals(safe)) safe = "_" + safe;
        if (safe.length() > 96) safe = safe.substring(0, 80) + "_" + Integer.toHexString(value.hashCode());
        return safe;
    }

    static final class Settings {
        final boolean enabled;
        final boolean structureScanOnServerStart;
        final int maxQueuedRecords;
        final long maxFileBytes;
        final int retainedFiles;
        final int maxClassEntriesPerMod;
        final int maxSymbolsPerMod;

        private Settings(boolean enabled, boolean scan, int queue, long bytes, int rotations, int maxClasses, int maxSymbols) {
            this.enabled = enabled;
            this.structureScanOnServerStart = scan;
            this.maxQueuedRecords = queue;
            this.maxFileBytes = bytes;
            this.retainedFiles = rotations;
            this.maxClassEntriesPerMod = maxClasses;
            this.maxSymbolsPerMod = maxSymbols;
        }

        static Settings defaults() { return new Settings(true, false, 4096, 2L * 1024L * 1024L, 5, 50000, 2500); }
        static Settings disabled() { return new Settings(false, false, 512, 1024L * 1024L, 2, 1000, 100); }

        static Settings load(Path file) throws IOException {
            if (!Files.exists(file)) {
                Settings d = defaults();
                JsonObject defaults = new JsonObject();
                defaults.addProperty("enabled", d.enabled);
                // Full archive scans are deliberately opt-in. Older generated configs may
                // contain structure_scan_on_server_start=true from the former default; the
                // new explicit key prevents that legacy default from competing with world join.
                defaults.addProperty("enable_static_mod_scan", d.structureScanOnServerStart);
                defaults.addProperty("structure_scan_on_server_start", false); // legacy display key
                defaults.addProperty("max_queued_records", d.maxQueuedRecords);
                defaults.addProperty("max_file_bytes", d.maxFileBytes);
                defaults.addProperty("retained_files_per_stream", d.retainedFiles);
                defaults.addProperty("max_class_entries_per_mod", d.maxClassEntriesPerMod);
                defaults.addProperty("max_symbols_per_mod", d.maxSymbolsPerMod);
                Files.createDirectories(file.getParent());
                Files.writeString(file, GSON.toJson(defaults), StandardCharsets.UTF_8);
                return d;
            }
            JsonObject json;
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                json = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
            } catch (RuntimeException invalid) {
                net.teramods.alicemod.AliceMOD.LOGGER.warn("Invalid Interaction Analyzer config; using safe defaults", invalid);
                return defaults();
            }
            Settings d = defaults();
            return new Settings(
                    bool(json, "enabled", d.enabled),
                    bool(json, "enable_static_mod_scan", d.structureScanOnServerStart),
                    clamp(integer(json, "max_queued_records", d.maxQueuedRecords), 256, 8192),
                    clampLong(longValue(json, "max_file_bytes", d.maxFileBytes), 256L * 1024L, 16L * 1024L * 1024L),
                    clamp(integer(json, "retained_files_per_stream", d.retainedFiles), 1, 10),
                    clamp(integer(json, "max_class_entries_per_mod", d.maxClassEntriesPerMod), 1000, 200000),
                    clamp(integer(json, "max_symbols_per_mod", d.maxSymbolsPerMod), 100, 10000));
        }

        private static boolean bool(JsonObject o, String key, boolean fallback) {
            try { return o.has(key) ? o.get(key).getAsBoolean() : fallback; }
            catch (RuntimeException ignored) { return fallback; }
        }
        private static int integer(JsonObject o, String key, int fallback) {
            try { return o.has(key) ? o.get(key).getAsInt() : fallback; }
            catch (RuntimeException ignored) { return fallback; }
        }
        private static long longValue(JsonObject o, String key, long fallback) {
            try { return o.has(key) ? o.get(key).getAsLong() : fallback; }
            catch (RuntimeException ignored) { return fallback; }
        }
        private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
        private static long clampLong(long v, long min, long max) { return Math.max(min, Math.min(max, v)); }
    }

    private static final class JsonArrayWriter {
        private static void writeClassifications(JsonObject record) {
            if (!record.has("classification") || !record.get("classification").isJsonArray()) return;
            com.google.gson.JsonArray categories = record.getAsJsonArray("classification");
            for (var category : categories) {
                if (!category.isJsonObject()) continue;
                JsonObject line = new JsonObject();
                line.add("record_id", record.has("record_id") ? record.get("record_id") : JsonNull.INSTANCE);
                line.add("timestamp", record.has("timestamp") ? record.get("timestamp") : JsonNull.INSTANCE);
                line.add("source_mod_id", record.has("source_mod_id") ? record.get("source_mod_id") : JsonNull.INSTANCE);
                line.add("target_entity_type", record.has("target_entity_type") ? record.get("target_entity_type") : JsonNull.INSTANCE);
                line.add("classification", category);
                appendRotated("classifications", "classifications", line);
            }
        }

        private static void writeEvidence(JsonObject record) {
            JsonObject line = new JsonObject();
            line.add("record_id", record.has("record_id") ? record.get("record_id") : JsonNull.INSTANCE);
            line.add("timestamp", record.has("timestamp") ? record.get("timestamp") : JsonNull.INSTANCE);
            line.add("evidence_level", record.has("evidence_level") ? record.get("evidence_level") : JsonNull.INSTANCE);
            line.add("observed_event", record.has("observed_event") ? record.get("observed_event") : JsonNull.INSTANCE);
            line.add("result", record.has("result") ? record.get("result") : JsonNull.INSTANCE);
            appendRotated("evidence", "evidence", line);
        }
    }
}
