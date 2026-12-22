package net.teramods.alicemod.analyzer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.registries.ForgeRegistries;
import net.teramods.alicemod.AliceMOD;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads public bytecode metadata and mod resources without defining/loading third-party classes. */
public final class StructureAnalyzer {
    private static final ExecutorService SCANNER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "AliceMOD-InteractionAnalyzer-Scanner");
        thread.setDaemon(true);
        // Static archive inspection is optional diagnostics, never a foreground
        // competitor with Minecraft's chunk-generation or connection threads.
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final Map<String, String> MOD_VERSIONS = new ConcurrentHashMap<>();
    private static final Map<String, String> MOD_IDS_BY_NAMESPACE = new ConcurrentHashMap<>();
    private static final int MAX_CLASS_BYTES = 2 * 1024 * 1024;
    private static final int MAX_MIXIN_CONFIG_BYTES = 256 * 1024;
    private static final long MAX_BYTES_PER_MOD = 32L * 1024L * 1024L;
    private static final long MAX_BYTES_PER_SCAN = 512L * 1024L * 1024L;

    private StructureAnalyzer() {}

    public static String versionFor(String modId) {
        return modId == null ? null : MOD_VERSIONS.get(modId);
    }

    public static String modIdForNamespace(String namespace) {
        return namespace == null ? null : MOD_IDS_BY_NAMESPACE.get(namespace);
    }

    static void scanAllModsAsync(MinecraftServer server) {
        try {
            List<ModDescriptor> mods = new ArrayList<>();
            for (IModInfo info : ModList.get().getMods()) {
                try {
                    String modId = info.getModId();
                    String namespace = info.getNamespace();
                    String version = String.valueOf(info.getVersion());
                    var owningFile = info.getOwningFile();
                    var modFile = owningFile == null ? null : owningFile.getFile();
                    Path path = modFile == null ? null : modFile.getFilePath();
                    MOD_VERSIONS.put(modId, version);
                    MOD_IDS_BY_NAMESPACE.put(modId, modId);
                    if (namespace != null && !namespace.isBlank()) MOD_IDS_BY_NAMESPACE.put(namespace, modId);
                    mods.add(new ModDescriptor(modId, namespace, version, path));
                } catch (RuntimeException | LinkageError unreadableModDescriptor) {
                    AliceMOD.LOGGER.debug("Interaction Analyzer skipped one unreadable mod descriptor", unreadableModDescriptor);
                }
            }
            JsonObject registries = runtimeRegistrySnapshot(server);
            AliceMOD.LOGGER.info("Interaction Analyzer static scan queued: mods={} byteBudget={} optIn=true",
                    mods.size(), MAX_BYTES_PER_SCAN);
            SCANNER.execute(() -> scanDescriptors(mods, registries));
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Interaction Analyzer could not enumerate mod descriptors", failure);
        }
    }

    private static void scanDescriptors(List<ModDescriptor> mods, JsonObject registries) {
        JsonObject summary = new JsonObject();
        summary.addProperty("generated_at", java.time.Instant.now().toString());
        summary.addProperty("scan_mode", "READ_ONLY_STATIC_METADATA_NO_CLASS_LOADING");
        summary.addProperty("mods_seen", mods.size());
        JsonArray results = new JsonArray();
        AtomicInteger scanned = new AtomicInteger();
        AtomicInteger skipped = new AtomicInteger();
        ScanBudget budget = new ScanBudget(MAX_BYTES_PER_SCAN);
        for (ModDescriptor descriptor : mods) {
            try {
                JsonObject report = scanMod(descriptor, registries, budget);
                AnalyzerRuntime.persistModReport(descriptor.modId, descriptor.version, report);
                results.add(summaryFor(report));
                scanned.incrementAndGet();
            } catch (Throwable failure) {
                skipped.incrementAndGet();
                AliceMOD.LOGGER.debug("Interaction Analyzer static scan skipped mod {}", descriptor.modId, failure);
            }
        }
        summary.add("mods", results);
        summary.addProperty("mods_scanned", scanned.get());
        summary.addProperty("mods_skipped", skipped.get());
        summary.addProperty("total_scan_byte_budget", MAX_BYTES_PER_SCAN);
        summary.addProperty("remaining_scan_byte_budget", budget.remaining);
        summary.addProperty("mixin_runtime_application", "NOT_VERIFIABLE_BY_STATIC_SCAN");
        summary.addProperty("event_bus_listener_registry", "NOT_ENUMERABLE_THROUGH_PUBLIC_FORGE_API");
        summary.addProperty("global_capability_registry", "NOT_ENUMERABLE_THROUGH_PUBLIC_FORGE_API");
        summary.addProperty("external_api_call_tracing", "NOT_AVAILABLE_WITHOUT_INSTRUMENTING_OR_MODIFYING_THIRD_PARTY_CODE");
        summary.add("runtime_registries", registries);
        AnalyzerRuntime.persistScanReport(summary);
        AliceMOD.LOGGER.info("AliceMOD Interaction Analyzer scanned {} mods; {} skipped", scanned.get(), skipped.get());
    }

    private static JsonObject scanMod(ModDescriptor mod, JsonObject registrySnapshot, ScanBudget budget) throws IOException {
        ScanData data = new ScanData(mod, AnalyzerRuntime.settings().maxClassEntriesPerMod,
                AnalyzerRuntime.settings().maxSymbolsPerMod, budget);
        Path file = mod.file;
        if (file == null) data.scanNote = "MOD_FILE_PATH_UNAVAILABLE";
        else if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) scanDirectory(file, data);
        else if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) scanZip(file, data);
        else data.scanNote = "MOD_FILE_PATH_NOT_READABLE";
        return data.toJson(registrySnapshot);
    }

    private static void scanZip(Path file, ScanData data) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            var entries = zip.entries();
            int visited = 0;
            while (entries.hasMoreElements() && visited < data.maxClassEntries) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                visited++;
                data.archiveEntriesVisited++;
                boolean mixinConfig = isMixinConfigName(name);
                boolean relevant = name.endsWith(".class") || mixinConfig || name.equals("META-INF/MANIFEST.MF");
                if (!relevant) continue;
                if (name.endsWith(".class") && !name.startsWith("META-INF/versions/") && !name.equals("module-info.class")) {
                    if (entry.getSize() > MAX_CLASS_BYTES) { data.oversizedClasses++; continue; }
                    int limit = data.entryLimit(MAX_CLASS_BYTES);
                    if (limit <= 0 || (entry.getSize() >= 0 && entry.getSize() > limit)) {
                        data.scanTruncated = true;
                        data.scanNote = data.budget.remaining <= 0
                                ? "GLOBAL_SCAN_BYTE_BUDGET_EXHAUSTED" : "PER_MOD_SCAN_BYTE_BUDGET_EXHAUSTED";
                        break;
                    }
                    try (InputStream in = zip.getInputStream(entry)) {
                        byte[] bytes = readBounded(in, limit);
                        data.consume(bytes.length);
                        scanClass(bytes, data);
                    } catch (IOException unreadable) { data.unreadableClasses++; }
                } else if (mixinConfig) {
                    if (entry.getSize() > MAX_MIXIN_CONFIG_BYTES) continue;
                    int limit = data.entryLimit(MAX_MIXIN_CONFIG_BYTES);
                    if (limit <= 0 || (entry.getSize() >= 0 && entry.getSize() > limit)) {
                        data.scanTruncated = true;
                        data.scanNote = data.budget.remaining <= 0
                                ? "GLOBAL_SCAN_BYTE_BUDGET_EXHAUSTED" : "PER_MOD_SCAN_BYTE_BUDGET_EXHAUSTED";
                        break;
                    }
                    try (InputStream in = zip.getInputStream(entry)) {
                        byte[] bytes = readBounded(in, limit);
                        data.consume(bytes.length);
                        scanMixinConfig(bytes, name, data);
                    } catch (IOException ignored) { data.invalidMixinConfigs++; }
                } else if (name.equals("META-INF/MANIFEST.MF")) {
                    if (entry.getSize() > 128 * 1024) continue;
                    int limit = data.entryLimit(128 * 1024);
                    if (limit <= 0 || (entry.getSize() >= 0 && entry.getSize() > limit)) {
                        data.scanTruncated = true;
                        data.scanNote = data.budget.remaining <= 0
                                ? "GLOBAL_SCAN_BYTE_BUDGET_EXHAUSTED" : "PER_MOD_SCAN_BYTE_BUDGET_EXHAUSTED";
                        break;
                    }
                    try (InputStream in = zip.getInputStream(entry)) {
                        byte[] bytes = readBounded(in, limit);
                        data.consume(bytes.length);
                        scanManifest(bytes, data);
                    } catch (IOException ignored) { data.scanNote = "MANIFEST_READ_FAILED"; }
                }
            }
            if (entries.hasMoreElements()) data.scanTruncated = true;
        }
    }

    private static void scanDirectory(Path directory, ScanData data) throws IOException {
        try (var stream = Files.walk(directory)) {
            var iterator = stream.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).iterator();
            int visited = 0;
            while (iterator.hasNext() && visited < data.maxClassEntries) {
                Path path = iterator.next();
                visited++;
                data.archiveEntriesVisited++;
                String name = directory.relativize(path).toString().replace('\\', '/');
                boolean mixinConfig = isMixinConfigName(name);
                boolean relevant = name.endsWith(".class") || mixinConfig || name.equals("META-INF/MANIFEST.MF");
                if (!relevant) continue;
                try {
                    if (name.endsWith(".class") && !name.startsWith("META-INF/versions/") && !name.equals("module-info.class")) {
                        long size = Files.size(path);
                        if (size > MAX_CLASS_BYTES) { data.oversizedClasses++; continue; }
                        int limit = data.entryLimit(MAX_CLASS_BYTES);
                        if (limit <= 0 || size > limit) {
                            data.scanTruncated = true;
                            data.scanNote = data.budget.remaining <= 0
                                    ? "GLOBAL_SCAN_BYTE_BUDGET_EXHAUSTED" : "PER_MOD_SCAN_BYTE_BUDGET_EXHAUSTED";
                            break;
                        }
                        byte[] bytes;
                        try (InputStream in = Files.newInputStream(path)) { bytes = readBounded(in, limit); }
                        data.consume(bytes.length);
                        scanClass(bytes, data);
                    } else if (mixinConfig) {
                        long size = Files.size(path);
                        if (size <= MAX_MIXIN_CONFIG_BYTES) {
                            int limit = data.entryLimit(MAX_MIXIN_CONFIG_BYTES);
                            if (limit <= 0 || size > limit) {
                            data.scanTruncated = true;
                            data.scanNote = data.budget.remaining <= 0
                                    ? "GLOBAL_SCAN_BYTE_BUDGET_EXHAUSTED" : "PER_MOD_SCAN_BYTE_BUDGET_EXHAUSTED";
                            break;
                        }
                            byte[] bytes;
                            try (InputStream in = Files.newInputStream(path)) { bytes = readBounded(in, limit); }
                            data.consume(bytes.length);
                            scanMixinConfig(bytes, name, data);
                        }
                    } else if (name.equals("META-INF/MANIFEST.MF")) {
                        long size = Files.size(path);
                        if (size <= 128 * 1024) {
                            int limit = data.entryLimit(128 * 1024);
                            if (limit <= 0 || size > limit) {
                            data.scanTruncated = true;
                            data.scanNote = data.budget.remaining <= 0
                                    ? "GLOBAL_SCAN_BYTE_BUDGET_EXHAUSTED" : "PER_MOD_SCAN_BYTE_BUDGET_EXHAUSTED";
                            break;
                        }
                            byte[] bytes;
                            try (InputStream in = Files.newInputStream(path)) { bytes = readBounded(in, limit); }
                            data.consume(bytes.length);
                            scanManifest(bytes, data);
                        }
                    }
                } catch (IOException unreadable) {
                    data.scanNote = "ONE_OR_MORE_ARCHIVE_ENTRIES_UNREADABLE";
                    if (name.endsWith(".class")) data.unreadableClasses++;
                }
            }
            if (iterator.hasNext()) data.scanTruncated = true;
        }
    }

    private static boolean isMixinConfigName(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        int slash = lower.lastIndexOf('/');
        String fileName = slash >= 0 ? lower.substring(slash + 1) : lower;
        return fileName.endsWith(".json") && fileName.contains("mixin");
    }

    private static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 8192));
        byte[] buffer = new byte[8192];
        int read;
        int total = 0;
        while ((read = in.read(buffer)) >= 0) {
            total += read;
            if (total > maxBytes) throw new IOException("Entry exceeded analysis byte limit");
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static void scanClass(byte[] bytes, ScanData data) {
        try {
            ClassReader reader = new ClassReader(bytes);
            reader.accept(new MetadataVisitor(data), ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            data.classEntries++;
        } catch (RuntimeException | LinkageError failure) {
            data.unreadableClasses++;
        }
    }

    private static void scanMixinConfig(byte[] bytes, String entryName, ScanData data) {
        try {
            JsonObject json = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject item = new JsonObject();
            item.addProperty("resource", entryName);
            addText(item, "package", json.get("package"));
            addText(item, "plugin", json.get("plugin"));
            addText(item, "required", json.get("required"));
            addText(item, "minVersion", json.get("minVersion"));
            addText(item, "compatibilityLevel", json.get("compatibilityLevel"));
            addText(item, "refmap", json.get("refmap"));
            addStringArray(item, "mixins", json.get("mixins"));
            addStringArray(item, "client", json.get("client"));
            addStringArray(item, "server", json.get("server"));
            data.mixinConfigs.add(item);
        } catch (RuntimeException ignored) {
            data.invalidMixinConfigs++;
        }
    }

    private static void scanManifest(byte[] bytes, ScanData data) {
        String value = new String(bytes, StandardCharsets.UTF_8);
        for (String line : value.split("\\R")) {
            String lower = line.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("fmlmodtype:") || lower.startsWith("modlauncher:") || lower.startsWith("tweakclass:")) {
                if (data.manifestHints.size() < 32) data.manifestHints.add(line.trim());
            }
        }
    }

    private static JsonObject runtimeRegistrySnapshot(MinecraftServer server) {
        JsonObject snapshot = new JsonObject();
        JsonObject entityTypes = new JsonObject();
        try {
            for (var type : ForgeRegistries.ENTITY_TYPES.getValues()) {
                ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(type);
                if (key == null) continue;
                addGrouped(entityTypes, key.getNamespace(), key.toString());
            }
        } catch (RuntimeException | LinkageError failure) {
            snapshot.addProperty("entity_type_registry_status", "READ_FAILED");
        }
        snapshot.add("entity_types_by_namespace", entityTypes);

        JsonObject damageTypes = new JsonObject();
        try {
            for (ResourceLocation key : server.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).keySet()) {
                addGrouped(damageTypes, key.getNamespace(), key.toString());
            }
        } catch (RuntimeException | LinkageError failure) {
            snapshot.addProperty("damage_type_registry_status", "READ_FAILED");
        }
        snapshot.add("damage_types_by_namespace", damageTypes);
        snapshot.addProperty("tag_registry_status", "TAGS_CAPTURED_WHEN_RELEVANT_EVENTS_ARE_OBSERVED");
        snapshot.addProperty("capability_registry_status", "NO_PUBLIC_GLOBAL_ENUMERATION_API");
        return snapshot;
    }

    private static void addGrouped(JsonObject object, String namespace, String value) {
        JsonArray values;
        if (object.has(namespace) && object.get(namespace).isJsonArray()) values = object.getAsJsonArray(namespace);
        else { values = new JsonArray(); object.add(namespace, values); }
        values.add(value);
    }

    private static void addText(JsonObject destination, String key, com.google.gson.JsonElement value) {
        if (value != null && !value.isJsonNull() && value.isJsonPrimitive()) destination.add(key, value);
    }

    private static void addStringArray(JsonObject destination, String key, com.google.gson.JsonElement value) {
        if (value != null && value.isJsonArray()) destination.add(key, value.deepCopy());
    }

    private static JsonObject summaryFor(JsonObject report) {
        JsonObject summary = new JsonObject();
        summary.add("mod_id", report.get("mod_id"));
        summary.add("version", report.get("version"));
        summary.add("source_file", report.get("source_file"));
        summary.add("public_class_count", report.get("public_class_count"));
        summary.add("public_method_count", report.get("public_method_count"));
        summary.add("public_field_count", report.get("public_field_count"));
        summary.add("mixin_config_count", report.get("mixin_config_count"));
        summary.add("mixin_target_count", report.get("mixin_target_count"));
        return summary;
    }

    private static final class ModDescriptor {
        final String modId;
        final String namespace;
        final String version;
        final Path file;
        ModDescriptor(String modId, String namespace, String version, Path file) {
            this.modId = modId; this.namespace = namespace; this.version = version; this.file = file;
        }
    }

    private static final class ScanBudget {
        long remaining;
        ScanBudget(long bytes) { this.remaining = bytes; }
    }

    private static final class ScanData {
        final ModDescriptor mod;
        final ScanBudget budget;
        long bytesRead;
        final int maxClassEntries;
        final int maxSymbols;
        final Set<String> packages = new TreeSet<>();
        final Set<String> publicClasses = new TreeSet<>();
        final Set<String> publicMethods = new TreeSet<>();
        final Set<String> publicFields = new TreeSet<>();
        final Set<String> publicApiInterfaces = new TreeSet<>();
        final Set<String> capabilityProviderClasses = new TreeSet<>();
        final Set<String> capabilityFields = new TreeSet<>();
        final Set<String> declaredEventHandlers = new TreeSet<>();
        final Set<String> eventBusSubscriberClasses = new TreeSet<>();
        final Set<String> mixinTargets = new TreeSet<>();
        final Set<String> mixinMethods = new TreeSet<>();
        final Set<String> symbolHints = new TreeSet<>();
        final JsonArray mixinConfigs = new JsonArray();
        final JsonArray manifestHints = new JsonArray();
        int archiveEntriesVisited;
        int classEntries, unreadableClasses, oversizedClasses, invalidMixinConfigs;
        boolean scanTruncated;
        String scanNote = "OK";
        ScanData(ModDescriptor mod, int maxClassEntries, int maxSymbols, ScanBudget budget) {
            this.mod = mod; this.maxClassEntries = maxClassEntries; this.maxSymbols = maxSymbols; this.budget = budget;
        }

        int entryLimit(int perEntryMax) {
            long remaining = Math.min(MAX_BYTES_PER_MOD - bytesRead, budget.remaining);
            return (int) Math.max(0L, Math.min((long) perEntryMax, remaining));
        }

        void consume(long count) {
            bytesRead += count;
            budget.remaining = Math.max(0L, budget.remaining - count);
        }

        JsonObject toJson(JsonObject registries) {
            JsonObject report = new JsonObject();
            report.addProperty("mod_id", mod.modId);
            report.addProperty("namespace", mod.namespace);
            report.addProperty("version", mod.version);
            report.addProperty("source_file", mod.file == null || mod.file.getFileName() == null ? null : mod.file.getFileName().toString());
            report.addProperty("evidence_level", EvidenceManager.STATIC_ANALYSIS);
            report.addProperty("scan_mode", "READ_ONLY_STATIC_METADATA_NO_CLASS_LOADING");
            report.addProperty("archive_entries_visited", archiveEntriesVisited);
            report.addProperty("class_entries_scanned", classEntries);
            report.addProperty("bytes_read", bytesRead);
            report.addProperty("per_mod_scan_byte_limit", MAX_BYTES_PER_MOD);
            report.addProperty("global_scan_byte_budget_remaining", budget.remaining);
            report.addProperty("class_entries_unreadable", unreadableClasses);
            report.addProperty("class_entries_oversized", oversizedClasses);
            report.addProperty("invalid_mixin_configs", invalidMixinConfigs);
            report.addProperty("scan_truncated", scanTruncated);
            report.addProperty("scan_note", scanNote);
            report.addProperty("public_class_count", publicClasses.size());
            report.addProperty("public_method_count", publicMethods.size());
            report.addProperty("public_field_count", publicFields.size());
            report.addProperty("mixin_config_count", mixinConfigs.size());
            report.addProperty("mixin_target_count", mixinTargets.size());
            report.add("packages", toArray(packages));
            report.add("public_classes", toArray(publicClasses));
            report.add("public_methods", toArray(publicMethods));
            report.add("public_fields", toArray(publicFields));
            report.add("public_api_types", toArray(publicApiInterfaces));
            report.add("capability_provider_classes", toArray(capabilityProviderClasses));
            report.add("capability_fields", toArray(capabilityFields));
            report.add("declared_event_handlers", toArray(declaredEventHandlers));
            report.add("event_bus_subscriber_classes", toArray(eventBusSubscriberClasses));
            report.add("mixin_configs", mixinConfigs);
            report.add("mixin_targets", toArray(mixinTargets));
            report.add("mixin_methods", toArray(mixinMethods));
            report.add("manifest_hints", manifestHints);
            report.add("symbol_hints", toArray(symbolHints));
            report.add("runtime_registries", registrySubset(registries, mod.namespace == null ? mod.modId : mod.namespace));
            report.add("classification_hints", classificationHints());
            report.addProperty("forge_event_listener_registration", "NOT_ENUMERABLE_THROUGH_PUBLIC_GLOBAL_API");
            report.addProperty("capability_registration_list", "NOT_ENUMERABLE_THROUGH_PUBLIC_GLOBAL_API");
            report.addProperty("mixin_application_status", "UNKNOWN_STATIC_SCAN_CANNOT_CONFIRM_RUNTIME_APPLICATION");
            report.addProperty("api_call_tracing", "NOT_OBSERVED_NO_THIRD_PARTY_INSTRUMENTATION");
            return report;
        }

        private JsonArray classificationHints() {
            JsonArray hints = new JsonArray();
            if (!mixinTargets.isEmpty() || mixinConfigs.size() > 0) {
                hints.add(EvidenceManager.classification("MIXIN_BASED", EvidenceManager.STATIC_ANALYSIS, 1.0D,
                        "Mixin configuration or @Mixin target metadata exists; successful application is unverified."));
            }
            if (!publicApiInterfaces.isEmpty() || !capabilityProviderClasses.isEmpty() || !capabilityFields.isEmpty()) {
                hints.add(EvidenceManager.classification("API_BASED", EvidenceManager.INFERRED, 0.2D,
                        "Public API-like types or capability declarations exist; their use for defense was not established."));
            }
            if (!declaredEventHandlers.isEmpty() || !eventBusSubscriberClasses.isEmpty()) {
                hints.add(EvidenceManager.classification("EVENT_BASED", EvidenceManager.STATIC_ANALYSIS, 0.5D,
                        "@SubscribeEvent or @EventBusSubscriber metadata was found; runtime registration and execution are not verified."));
            }
            for (String hint : symbolHints) {
                String lower = hint.toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("whitelist") || lower.contains("allowlist")) {
                    hints.add(EvidenceManager.classification("WHITELIST_BASED", EvidenceManager.INFERRED, 0.25D,
                            "A public symbol name contains an allow/whitelist term; implementation semantics are not verified: " + hint));
                } else if (lower.contains("blacklist") || lower.contains("denylist")) {
                    hints.add(EvidenceManager.classification("BLACKLIST_BASED", EvidenceManager.INFERRED, 0.25D,
                            "A public symbol name contains a deny/blacklist term; implementation semantics are not verified: " + hint));
                }
            }
            return hints;
        }

        private JsonObject registrySubset(JsonObject registries, String namespace) {
            JsonObject result = new JsonObject();
            for (String key : List.of("entity_types_by_namespace", "damage_types_by_namespace")) {
                if (registries.has(key) && registries.getAsJsonObject(key).has(namespace)) {
                    result.add(key, new JsonObject());
                    result.getAsJsonObject(key).add(namespace, registries.getAsJsonObject(key).get(namespace).deepCopy());
                }
            }
            return result;
        }

        private JsonArray toArray(Collection<String> values) {
            JsonArray array = new JsonArray();
            int count = 0;
            for (String value : values) {
                if (count++ >= maxSymbols) break;
                array.add(value);
            }
            return array;
        }
    }

    private static final class MetadataVisitor extends ClassVisitor {
        private final ScanData data;
        private String className;
        private boolean publicClass;
        private boolean capabilityProvider;
        MetadataVisitor(ScanData data) { super(Opcodes.ASM9); this.data = data; }

        @Override public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            className = name.replace('/', '.');
            publicClass = (access & Opcodes.ACC_PUBLIC) != 0;
            if (name.contains("/")) data.packages.add(name.substring(0, name.lastIndexOf('/')).replace('/', '.'));
            if (publicClass && data.publicClasses.size() < data.maxSymbols) data.publicClasses.add(className);
            if (publicClass) addClassSymbolHint(className);
            if (publicClass && (name.contains("/api/") || name.endsWith("API") || name.endsWith("Api"))
                    && data.publicApiInterfaces.size() < data.maxSymbols) data.publicApiInterfaces.add(className);
            if (interfaces != null) {
                for (String iface : interfaces) {
                    String normalized = iface.replace('/', '.');
                    if (normalized.endsWith("API") || normalized.contains(".api.")) {
                        if (publicClass && data.publicApiInterfaces.size() < data.maxSymbols) data.publicApiInterfaces.add(className + " -> " + normalized);
                    }
                    if (normalized.endsWith("ICapabilityProvider") || normalized.endsWith("ICapabilitySerializable")) capabilityProvider = true;
                }
            }
        }

        @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if ("Lnet/minecraftforge/fml/common/Mod$EventBusSubscriber;".equals(descriptor)) {
                if (data.eventBusSubscriberClasses.size() < data.maxSymbols) data.eventBusSubscriberClasses.add(className);
            }
            if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(descriptor)) {
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override public void visit(String name, Object value) {
                        if ("targets".equals(name) && value instanceof String target) data.mixinTargets.add(target);
                        if ("value".equals(name) && value instanceof Type type) data.mixinTargets.add(type.getClassName());
                    }
                    @Override public AnnotationVisitor visitArray(String name) {
                        if (!"value".equals(name) && !"targets".equals(name)) return null;
                        return new AnnotationVisitor(Opcodes.ASM9) {
                            @Override public void visit(String ignored, Object value) {
                                if (value instanceof Type type) data.mixinTargets.add(type.getClassName());
                                else if (value instanceof String target) data.mixinTargets.add(target);
                            }
                        };
                    }
                };
            }
            return null;
        }

        @Override public void visitEnd() {
            if (capabilityProvider && publicClass && data.capabilityProviderClasses.size() < data.maxSymbols) data.capabilityProviderClasses.add(className);
        }

        @Override public org.objectweb.asm.FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            if (publicClass && (access & Opcodes.ACC_PUBLIC) != 0 && data.publicFields.size() < data.maxSymbols) {
                data.publicFields.add(className + "#" + name + ":" + descriptor);
                if (descriptor.contains("Capability") && data.capabilityFields.size() < data.maxSymbols)
                    data.capabilityFields.add(className + "#" + name + ":" + descriptor);
                addSymbolHint(name);
            }
            return null;
        }

        @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            if (publicClass && (access & Opcodes.ACC_PUBLIC) != 0 && data.publicMethods.size() < data.maxSymbols) {
                data.publicMethods.add(className + "#" + name + descriptor);
                addSymbolHint(name);
            }
            return new MethodVisitor(Opcodes.ASM9) {
                @Override public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    if ("Lnet/minecraftforge/eventbus/api/SubscribeEvent;".equals(annotationDescriptor)) {
                        Type[] arguments = Type.getArgumentTypes(descriptor);
                        String eventType = arguments.length == 0 ? "unknown" : arguments[0].getClassName();
                        return new AnnotationVisitor(Opcodes.ASM9) {
                            private String priority = "DEFAULT";
                            private boolean receiveCanceled;
                            @Override public void visit(String attribute, Object value) {
                                if ("priority".equals(attribute) && value != null) priority = String.valueOf(value);
                                if ("receiveCanceled".equals(attribute) && value instanceof Boolean flag) receiveCanceled = flag;
                            }
                            @Override public void visitEnum(String attribute, String enumDescriptor, String value) {
                                if ("priority".equals(attribute)) priority = value;
                            }
                            @Override public void visitEnd() {
                                if (data.declaredEventHandlers.size() < data.maxSymbols)
                                    data.declaredEventHandlers.add(className + "#" + name + " -> " + eventType
                                            + " [priority=" + priority + ", receiveCanceled=" + receiveCanceled + "]");
                            }
                        };
                    }
                    if ("Lorg/spongepowered/asm/mixin/Overwrite;".equals(annotationDescriptor)) {
                        if (data.mixinMethods.size() < data.maxSymbols)
                            data.mixinMethods.add(className + "#" + name + descriptor + " -> @Overwrite");
                    }
                    if (annotationDescriptor.startsWith("Lorg/spongepowered/asm/mixin/injection/")) {
                        return new AnnotationVisitor(Opcodes.ASM9) {
                            @Override public void visit(String attr, Object value) {
                                if ("method".equals(attr) && value instanceof String method && data.mixinMethods.size() < data.maxSymbols)
                                    data.mixinMethods.add(className + "#" + name + " -> " + method);
                            }
                            @Override public AnnotationVisitor visitArray(String attr) {
                                if (!"method".equals(attr)) return null;
                                return new AnnotationVisitor(Opcodes.ASM9) {
                                    @Override public void visit(String ignored, Object value) {
                                        if (value instanceof String method && data.mixinMethods.size() < data.maxSymbols)
                                            data.mixinMethods.add(className + "#" + name + " -> " + method);
                                    }
                                };
                            }
                        };
                    }
                    return null;
                }
            };
        }

        private void addClassSymbolHint(String name) {
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            if ((lower.contains("whitelist") || lower.contains("allowlist") || lower.contains("blacklist") || lower.contains("denylist"))
                    && data.symbolHints.size() < data.maxSymbols) data.symbolHints.add(name);
        }

        private void addSymbolHint(String name) {
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            if ((lower.contains("whitelist") || lower.contains("allowlist") || lower.contains("blacklist") || lower.contains("denylist"))
                    && data.symbolHints.size() < data.maxSymbols) data.symbolHints.add(className + "#" + name);
        }
    }
}
