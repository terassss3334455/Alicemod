package net.teramods.alicemod.analyzer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Read-only query facade over the analyzer's JSON/JSONL compatibility database. */
public final class CompatibilityDatabase {
    private static final ThreadFactory QUERY_THREAD_FACTORY = runnable -> {
        Thread thread = new Thread(runnable, "AliceMOD-InteractionAnalyzer-Query");
        thread.setDaemon(true);
        return thread;
    };
    private static final ThreadPoolExecutor QUERY_EXECUTOR = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(32),
            QUERY_THREAD_FACTORY, new ThreadPoolExecutor.AbortPolicy());

    private CompatibilityDatabase() {}

    private static void submitQuery(CompletableFuture<?> future, Runnable task) {
        try {
            QUERY_EXECUTOR.execute(task);
        } catch (RejectedExecutionException overloaded) {
            future.completeExceptionally(new IllegalStateException(
                    "Interaction Analyzer query queue is full; retry after an earlier query completes", overloaded));
        }
    }

    public static CompletableFuture<List<JsonObject>> searchAsync(AnalyzerSearchQuery query, int maxResults) {
        int limit = Math.max(1, Math.min(10000, maxResults));
        CompletableFuture<List<JsonObject>> future = new CompletableFuture<>();
        if (!AnalyzerRuntime.isEnabled()) {
            future.complete(List.of());
            return future;
        }
        submitQuery(future, () -> {
            try { future.complete(searchNow(query == null ? new AnalyzerSearchQuery() : query, limit)); }
            catch (Throwable failure) { future.completeExceptionally(failure); }
        });
        return future;
    }

    /** Search static per-mod reports (public types, APIs, mixins, registries) away from the game thread. */
    public static CompletableFuture<List<JsonObject>> searchStructuresAsync(AnalyzerSearchQuery query, int maxResults) {
        int limit = Math.max(1, Math.min(10000, maxResults));
        CompletableFuture<List<JsonObject>> future = new CompletableFuture<>();
        if (!AnalyzerRuntime.isEnabled()) { future.complete(List.of()); return future; }
        submitQuery(future, () -> {
            try { future.complete(searchStructuresNow(query == null ? new AnalyzerSearchQuery() : query, limit)); }
            catch (Throwable failure) { future.completeExceptionally(failure); }
        });
        return future;
    }

    public static CompletableFuture<JsonObject> readModReportAsync(String modId, String version) {
        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        if (!AnalyzerRuntime.isEnabled() || modId == null || version == null) {
            future.complete(new JsonObject()); return future;
        }
        submitQuery(future, () -> {
            try {
                Path file = AnalyzerRuntime.root().resolve("mods").resolve(AnalyzerRuntime.safeSegment(modId))
                        .resolve(AnalyzerRuntime.safeSegment(version) + ".json");
                if (!Files.exists(file)) { future.complete(new JsonObject()); return; }
                try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    future.complete(JsonParser.parseReader(reader).getAsJsonObject());
                }
            } catch (Throwable failure) { future.completeExceptionally(failure); }
        });
        return future;
    }

    private static List<JsonObject> searchStructuresNow(AnalyzerSearchQuery query, int limit) throws IOException {
        Path directory = AnalyzerRuntime.root().resolve("mods");
        if (!Files.isDirectory(directory)) return List.of();
        List<Path> files;
        try (Stream<Path> stream = Files.walk(directory)) {
            files = stream.filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(Path::toString)).limit(20000).toList();
        }
        List<JsonObject> matches = new ArrayList<>();
        for (Path file : files) {
            JsonObject report;
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                report = JsonParser.parseReader(reader).getAsJsonObject();
            } catch (RuntimeException invalid) { continue; }
            if (!contains(report, "mod_id", query.modId) || !contains(report, "version", query.modVersion)) continue;
            if (!containsArrayText(report, "packages", query.packageName)) continue;
            if (!containsArrayText(report, "public_classes", query.publicClass)) continue;
            if (!containsArrayText(report, "public_methods", query.publicMethod)) continue;
            if (query.api != null && !query.api.isBlank()) {
                boolean apiMatch = containsArrayText(report, "public_api_types", query.api)
                        || containsArrayText(report, "capability_provider_classes", query.api)
                        || containsArrayText(report, "capability_fields", query.api);
                if (!apiMatch) continue;
            }
            if (query.entityType != null && !query.entityType.isBlank()
                    && !containsArrayText(report, "mixin_targets", query.entityType)
                    && !containsRegistryNamespaceValue(report, "entity_types_by_namespace", query.entityType)) continue;
            if (query.damageType != null && !query.damageType.isBlank()
                    && !containsRegistryNamespaceValue(report, "damage_types_by_namespace", query.damageType)) continue;
            if (!containsArrayText(report, "declared_event_handlers", query.event)) continue;
            if (!arrayContains(report, "classification_hints", query.classification)) continue;
            if (!contains(report, "evidence_level", query.evidenceLevel)) continue;
            matches.add(report);
            if (matches.size() >= limit) break;
        }
        return List.copyOf(matches);
    }

    public static CompletableFuture<JsonObject> readIndexAsync() {
        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        if (!AnalyzerRuntime.isEnabled()) {
            future.complete(new JsonObject());
            return future;
        }
        submitQuery(future, () -> {
            try {
                Path index = AnalyzerRuntime.root().resolve("index.json");
                if (!Files.exists(index)) { future.complete(new JsonObject()); return; }
                try (var reader = Files.newBufferedReader(index, StandardCharsets.UTF_8)) {
                    future.complete(JsonParser.parseReader(reader).getAsJsonObject());
                }
            } catch (Throwable failure) { future.completeExceptionally(failure); }
        });
        return future;
    }

    private static List<JsonObject> searchNow(AnalyzerSearchQuery query, int limit) throws IOException {
        Path directory = AnalyzerRuntime.root().resolve("interactions");
        if (!Files.isDirectory(directory)) return List.of();
        List<Path> files;
        try (Stream<Path> stream = Files.list(directory)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().startsWith("interactions.jsonl"))
                    .sorted(Comparator.comparingInt(CompatibilityDatabase::rotationIndex)).toList();
        }
        List<JsonObject> matches = new ArrayList<>();
        outer:
        for (Path file : files) {
            try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank()) continue;
                    JsonObject value;
                    try { value = JsonParser.parseString(line).getAsJsonObject(); }
                    catch (RuntimeException invalid) { continue; }
                    if (matches(value, query)) {
                        matches.add(value);
                        if (matches.size() >= limit) break outer;
                    }
                }
            }
        }
        return List.copyOf(matches);
    }

    private static int rotationIndex(Path file) {
        String name = file.getFileName().toString();
        String suffix = "interactions.jsonl";
        if (name.equals(suffix)) return 0;
        if (!name.startsWith(suffix + ".")) return Integer.MAX_VALUE;
        try { return Integer.parseInt(name.substring((suffix + ".").length())); }
        catch (NumberFormatException ignored) { return Integer.MAX_VALUE; }
    }

    private static boolean containsRegistryNamespaceValue(JsonObject report, String registryName, String filter) {
        if (filter == null || filter.isBlank()) return true;
        if (!report.has("runtime_registries") || !report.get("runtime_registries").isJsonObject()) return false;
        JsonObject registries = report.getAsJsonObject("runtime_registries");
        if (!registries.has(registryName) || !registries.get(registryName).isJsonObject()) return false;
        JsonObject grouped = registries.getAsJsonObject(registryName);
        for (String namespace : grouped.keySet()) {
            if (namespace.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) return true;
            if (containsArrayText(grouped, namespace, filter)) return true;
        }
        return false;
    }

    private static boolean matches(JsonObject value, AnalyzerSearchQuery query) {
        boolean sourceModMatch = contains(value, "source_mod_id", query.modId)
                && contains(value, "source_mod_version", query.modVersion);
        boolean targetModMatch = contains(value, "target_mod_id", query.modId)
                && contains(value, "target_mod_version", query.modVersion);
        boolean hasModFilter = (query.modId != null && !query.modId.isBlank())
                || (query.modVersion != null && !query.modVersion.isBlank());
        if (hasModFilter && !sourceModMatch && !targetModMatch) return false;
        if (query.entityType != null && !query.entityType.isBlank()
                && !contains(value, "target_entity_type", query.entityType)
                && !containsNested(value, "additional_information", "actor_entity_type", query.entityType)
                && !containsNested(value, "additional_information", "direct_entity_type", query.entityType)) return false;
        if (!contains(value, "target_entity_uuid", query.targetEntityUuid)) return false;
        if (!contains(value, "related_class", query.relatedClass)) return false;
        if (!contains(value, "related_method", query.relatedMethod)) return false;
        if (!arrayContains(value, "classification", query.classification)) return false;
        if (!arrayContainsText(value, "observed_tag", query.tag)) return false;
        if (!contains(value, "observed_event", query.event)) return false;
        if (!contains(value, "observed_api", query.api)) return false;
        if (!containsNested(value, "additional_information", "damage_type", query.damageType)) return false;
        if (!contains(value, "evidence_level", query.evidenceLevel)) return false;
        String timestamp = string(value, "timestamp");
        if (query.fromTimestamp != null && (timestamp == null || timestamp.compareTo(query.fromTimestamp) < 0)) return false;
        if (query.toTimestamp != null && (timestamp == null || timestamp.compareTo(query.toTimestamp) > 0)) return false;
        return true;
    }

    private static boolean contains(JsonObject value, String key, String filter) {
        if (filter == null || filter.isBlank()) return true;
        String found = string(value, key);
        return found != null && found.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT));
    }

    private static boolean containsArrayText(JsonObject value, String key, String filter) {
        if (filter == null || filter.isBlank()) return true;
        if (!value.has(key) || !value.get(key).isJsonArray()) return false;
        for (JsonElement element : value.getAsJsonArray(key)) {
            if (!element.isJsonNull() && element.toString().toLowerCase(Locale.ROOT)
                    .contains(filter.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static boolean containsNested(JsonObject value, String parent, String key, String filter) {
        if (filter == null || filter.isBlank()) return true;
        if (!value.has(parent) || !value.get(parent).isJsonObject()) return false;
        return contains(value.getAsJsonObject(parent), key, filter);
    }

    private static boolean arrayContains(JsonObject value, String key, String filter) {
        if (filter == null || filter.isBlank()) return true;
        if (!value.has(key) || !value.get(key).isJsonArray()) return false;
        for (JsonElement element : value.getAsJsonArray(key)) {
            if (element.isJsonObject() && contains(element.getAsJsonObject(), "category", filter)) return true;
        }
        return false;
    }

    private static boolean arrayContainsText(JsonObject value, String key, String filter) {
        if (filter == null || filter.isBlank()) return true;
        if (!value.has(key) || !value.get(key).isJsonArray()) return false;
        for (JsonElement element : value.getAsJsonArray(key)) {
            if (!element.isJsonNull() && element.getAsString().toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static String string(JsonObject value, String key) {
        try { return !value.has(key) || value.get(key).isJsonNull() ? null : value.get(key).getAsString(); }
        catch (RuntimeException ignored) { return null; }
    }
}
