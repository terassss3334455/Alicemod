package net.teramods.alicemod.sovereign;

import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.config.AliceConfig;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.net.URL;
import java.nio.file.Paths;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.jar.JarFile;
import java.lang.module.ModuleDescriptor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Opt-in cross-mod combat trace. It never changes combat decisions. */
public final class SovereignCrossModDiagnostics {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile Boolean enabledOverride;
    private static final Object FILE_LOCK = new Object();
    private static final AtomicLong EVENT_SEQUENCE = new AtomicLong();
    private static final ConcurrentHashMap<String, AtomicLong> TRACE_COUNTS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> LAST_TRACE_NANOS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, AtomicLong> LAST_WRITTEN_COUNTS = new ConcurrentHashMap<>();
    private static final long TRACE_DETAIL_INTERVAL_NANOS = 2_000_000_000L;
    private static final ConcurrentHashMap<String, String> MOD_ID_CACHE = new ConcurrentHashMap<>();
    private static final Pattern MOD_ID_PATTERN = Pattern.compile("(?m)^\\s*modId\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern UUID_PATTERN = Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Path LOG_FILE = FMLPaths.GAMEDIR.get().resolve("logs/alicemod-crossmod-debug.log");

    private SovereignCrossModDiagnostics() { }

    public static boolean isEnabled() {
        Boolean override = enabledOverride;
        if (override != null) return override;
        try { return AliceConfig.CROSSMOD_DIAGNOSTICS_ENABLED.get(); }
        catch (Throwable unavailableConfig) { return false; }
    }

    public static void setEnabled(boolean value) {
        enabledOverride = value;
        TRACE_COUNTS.clear();
        LAST_TRACE_NANOS.clear();
        LAST_WRITTEN_COUNTS.clear();
        write("CONTROL", "target=- decision=" + (value ? "DEBUG_ON" : "DEBUG_OFF")
                + " detailSampling=one-per-key-per-2s counters=aggregated file=logs/alicemod-crossmod-debug.log");
    }

    public static Path getLogFile() { return LOG_FILE; }

    /** Start a new trace file without touching any game or mod files. */
    public static void clearLog() {
        synchronized (FILE_LOCK) {
            try {
                Files.createDirectories(LOG_FILE.getParent());
                Files.writeString(LOG_FILE, "", StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
            } catch (Throwable failure) {
                LOGGER.error("[AliceMOD-CROSSMOD] Could not clear diagnostic log: {}", failure.toString());
            }
        }
        write("CONTROL", "target=- decision=LOG_CLEARED file=logs/alicemod-crossmod-debug.log");
    }

    public static void trace(String phase, Entity target, String decision, String detail) {
        if (!isEnabled()) return;
        // This method is called from hot Entity/Block/Fluid tick gates. Counting is cheap; reflection,
        // stack walking and synchronous file I/O are sampled so diagnostics cannot become the lag source.
        String targetType = target == null ? "<none>" : String.valueOf(target.getType());
        String key = String.valueOf(phase) + '|' + String.valueOf(decision) + '|' + targetType;
        long total = TRACE_COUNTS.computeIfAbsent(key, ignored -> new AtomicLong()).incrementAndGet();
        long now = System.nanoTime();
        final boolean[] emit = {false};
        LAST_TRACE_NANOS.compute(key, (ignored, previous) -> {
            if (previous == null || now - previous >= TRACE_DETAIL_INTERVAL_NANOS) {
                emit[0] = true;
                return now;
            }
            return previous;
        });
        if (!emit[0]) return;
        long previousCount = LAST_WRITTEN_COUNTS.computeIfAbsent(key, ignored -> new AtomicLong()).getAndSet(total);
        long coalesced = Math.max(1L, total - previousCount);
        StringBuilder out = new StringBuilder(512);
        out.append("event=").append(EVENT_SEQUENCE.incrementAndGet())
                .append(" phase=").append(clean(phase))
                .append(" time=").append(Instant.now())
                .append(" thread=").append(Thread.currentThread().getName())
                .append(" decision=").append(clean(decision))
                .append(" coalescedCount=").append(coalesced)
                .append(" activeAttackScope=").append(clean(SovereignPriorityController.debugScopeSnapshot()));
        if (target != null) {
            out.append(" targetType=").append(target.getType())
                    .append(" targetClass=").append(target.getClass().getName())
                    .append(" targetId=").append(target.getId())
                    .append(" targetUUIDHash=").append(hashIdentifier(target.getUUID().toString()))
                    .append(" dimension=").append(target.level().dimension().location())
                    .append(" pos=").append(fmt(target.getX())).append(',')
                    .append(fmt(target.getY())).append(',').append(fmt(target.getZ()))
                    .append(" targetOrigin=").append(origin(target.getClass()));
        } else out.append(" target=<none>");
        if (detail != null && !detail.isBlank()) out.append(" detail=").append(clean(detail));
        out.append(" foreignCaller=").append(callerIdentity())
                .append(" callerTrace=").append(stackTrace());
        write(phase, out.toString());
    }

    /**
     * Runtime inventory without Class.forName/reflection against third-party internals.
     * This is deliberate: no foreign Mixin classes are loaded, rewritten, or inspected.
     * The ordinary Forge Companion MOD starts a file-based observer; no transformers are registered.
     */
    public static void snapshotRuntime() {
        write("SNAPSHOT", "runtime inventory begin; Java=" + System.getProperty("java.version")
                + " classInspection=resource-only thirdPartyReflection=disabled");
        write("COMPANION_MODE", "forgeMod=alicemod_companion; earlyTransformationService=disabled; transformers=0; foreignClassScan=false");
        Path companionStatus = FMLPaths.GAMEDIR.get().resolve("config/alicemod/companion/status.json");
        if (Files.isRegularFile(companionStatus)) {
            try {
                for (String line : Files.readAllLines(companionStatus, StandardCharsets.UTF_8))
                    write("COMPANION_STATUS", redactLocalPath(line));
            } catch (Throwable failure) {
                write("COMPANION_STATUS", "readFailed=" + failure.getClass().getSimpleName());
            }
        } else {
            write("COMPANION_STATUS", "notYetPublished");
        }

        Path modsDir = FMLPaths.MODSDIR.get();
        write("MOD_INVENTORY", "modsDir=" + (modsDir == null ? "unavailable" : modsDir.getFileName()));
        if (modsDir != null && Files.isDirectory(modsDir)) {
            try (var paths = Files.list(modsDir)) {
                paths.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                        .sorted()
                        .forEach(SovereignCrossModDiagnostics::inventoryJar);
            } catch (Throwable failure) {
                write("MOD_INVENTORY", "scanFailed=" + failure.getClass().getName() + ":" + failure.getMessage());
            }
        }

        // Show the actual executing call chain, with resource-derived JAR/mod attribution.
        write("SNAPSHOT_STACK", stackTrace());
        write("SNAPSHOT", "runtime inventory end");
    }

    private static void inventoryJar(Path path) {
        String name = path.getFileName().toString();
        try (JarFile jar = new JarFile(path.toFile())) {
            String ids = readModIds(path.toUri().toURL());
            String mixins = "none";
            if (jar.getManifest() != null) {
                String value = jar.getManifest().getMainAttributes().getValue("MixinConfigs");
                if (value != null && !value.isBlank()) mixins = value;
            }
            String module = "no-module-info";
            String service = "not-declared";
            JarFile jf = jar;
            var moduleEntry = jf.getJarEntry("module-info.class");
            if (moduleEntry != null) {
                try (var input = jf.getInputStream(moduleEntry)) {
                    ModuleDescriptor descriptor = ModuleDescriptor.read(input);
                    module = descriptor.name();
                    boolean provider = descriptor.provides().stream().anyMatch(p ->
                            p.service().equals("cpw.mods.modlauncher.api.ITransformationService")
                                    && p.providers().contains("net.teramods.alicemod.prelaunch.AliceModPrelaunchService"));
                    service = provider ? "ITransformationService:AliceModPrelaunchService" : "module-provides-missing";
                } catch (Throwable ignored) {
                    module = "module-info-unreadable";
                    service = "descriptor-check-failed";
                }
            }
            boolean serviceFile = jar.getJarEntry("META-INF/services/cpw.mods.modlauncher.api.ITransformationService") != null;
            boolean companionDeclared = java.util.Arrays.asList(ids.split(",")).contains("alicemod_companion");
            String companionMode = "not-companion";
            if (companionDeclared) {
                boolean normalMod = jar.getJarEntry("META-INF/mods.toml") != null
                        && jar.getJarEntry("net/teramods/alicemod/prelaunch/AliceModCompanionMod.class") != null
                        && moduleEntry == null && !serviceFile;
                companionMode = normalMod ? "ordinary-forge-mod-no-early-service" : "invalid-or-legacy-service-artifact";
            }
            write("MOD_JAR", "jar=" + name + " modIds=" + ids + " mixinConfigs=" + mixins
                    + " jpmsModule=" + module + " jpmsService=" + service + " serviceFile=" + serviceFile
                    + " companionMode=" + companionMode);
        } catch (Throwable failure) {
            write("MOD_JAR", "jar=" + name + " inspectionFailed=" + failure.getClass().getName());
        }
    }

    public static String describeCandidates(Object[] candidates) {
        if (candidates == null) return "candidates=null";
        List<String> values = new ArrayList<>();
        for (int i = 0; i < Math.min(candidates.length, 24); i++) {
            Object candidate = candidates[i];
            if (candidate == null) values.add(i + "=null");
            else values.add(i + "=" + candidate.getClass().getName()
                    + (candidate instanceof Class<?> c ? "(" + c.getName() + ")" : ""));
        }
        return "candidateCount=" + candidates.length + " candidates=" + values;
    }

    private static String stackTrace() {
        StackTraceElement[] frames = Thread.currentThread().getStackTrace();
        StringBuilder out = new StringBuilder();
        int included = 0;
        for (StackTraceElement frame : frames) {
            String cls = frame.getClassName();
            if (cls.equals(Thread.class.getName()) || cls.startsWith(SovereignCrossModDiagnostics.class.getName())) continue;
            if (included++ > 0) out.append(" <- ");
            FrameOrigin origin = originForClassName(cls);
            out.append(cls).append('#').append(frame.getMethodName())
                    .append('(').append(frame.getFileName()).append(':').append(frame.getLineNumber()).append(')')
                    .append("{modIds=").append(origin.modIds())
                    .append(",jar=").append(origin.jar()).append('}');
            if (included >= 24) break;
        }
        return out.toString();
    }

    /** First non-AliceMOD/non-Minecraft caller: the external mod method behind the gate. */
    private static String callerIdentity() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String cls = frame.getClassName();
            if (cls.equals(Thread.class.getName()) || cls.startsWith("net.teramods.alicemod.")
                    || cls.startsWith("net.minecraft.") || cls.startsWith("net.minecraftforge.")
                    || cls.startsWith("org.spongepowered.") || cls.startsWith("java.")
                    || cls.startsWith("jdk.")) continue;
            FrameOrigin origin = originForClassName(cls);
            return cls + "#" + frame.getMethodName() + "(" + frame.getFileName() + ":" + frame.getLineNumber()
                    + ") modIds=" + origin.modIds() + " jar=" + origin.jar();
        }
        return "no-third-party-frame-found";
    }

    private record FrameOrigin(String modIds, String jar) { }

    private static FrameOrigin originForClassName(String className) {
        try {
            String resource = className.replace('.', '/') + ".class";
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            URL location = loader == null ? ClassLoader.getSystemResource(resource) : loader.getResource(resource);
            if (location == null) return new FrameOrigin("unresolved", "unresolved");
            return originForResource(location, resource);
        } catch (Throwable ignored) {
            return new FrameOrigin("unresolved", "unresolved");
        }
    }

    private static String origin(Class<?> type) {
        try {
            URL location = type.getProtectionDomain().getCodeSource() == null
                    ? null : type.getProtectionDomain().getCodeSource().getLocation();
            if (location == null) return "modIds=unknown,jar=unknown";
            FrameOrigin origin = originForLocation(location);
            return "modIds=" + origin.modIds() + ",jar=" + origin.jar();
        } catch (Throwable ignored) {
            return "modIds=unavailable,jar=unavailable";
        }
    }

    private static FrameOrigin originForResource(URL resourceUrl, String resourceName) {
        try {
            if ("jar".equalsIgnoreCase(resourceUrl.getProtocol())) {
                java.net.JarURLConnection connection = (java.net.JarURLConnection) resourceUrl.openConnection();
                return originForLocation(connection.getJarFileURL());
            }
            if ("file".equalsIgnoreCase(resourceUrl.getProtocol())) {
                Path classFile = Paths.get(resourceUrl.toURI());
                String normalized = classFile.toString().replace('\\', '/');
                String suffix = resourceName;
                if (normalized.endsWith(suffix)) {
                    Path root = Paths.get(normalized.substring(0, normalized.length() - suffix.length()));
                    return originForLocation(root.toUri().toURL());
                }
            }
        } catch (Throwable ignored) { }
        return new FrameOrigin("unknown", resourceUrl.getProtocol());
    }

    private static FrameOrigin originForLocation(URL source) {
        try {
            String jar;
            if ("file".equalsIgnoreCase(source.getProtocol())) {
                Path path = Paths.get(source.toURI());
                jar = path.getFileName() == null ? "unknown" : path.getFileName().toString();
            } else {
                jar = source.getProtocol();
            }
            String ids = MOD_ID_CACHE.computeIfAbsent(source.toExternalForm(), ignored -> readModIds(source));
            return new FrameOrigin(ids, jar);
        } catch (Throwable ignored) {
            return new FrameOrigin("unavailable", "unavailable");
        }
    }

    private static String readModIds(URL source) {
        try {
            if (!"file".equalsIgnoreCase(source.getProtocol())) return "unknown";
            Path path = Paths.get(source.toURI());
            String toml = null;
            if (Files.isDirectory(path)) {
                Path metadata = path.resolve("META-INF/mods.toml");
                if (Files.isRegularFile(metadata)) toml = Files.readString(metadata, StandardCharsets.UTF_8);
            } else if (Files.isRegularFile(path)) {
                try (JarFile jar = new JarFile(path.toFile())) {
                    var entry = jar.getJarEntry("META-INF/mods.toml");
                    if (entry != null) try (var in = jar.getInputStream(entry)) {
                        toml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            }
            if (toml == null) return "unknown";
            Matcher matcher = MOD_ID_PATTERN.matcher(toml);
            java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
            while (matcher.find()) ids.add(matcher.group(1));
            return ids.isEmpty() ? "unknown" : String.join(",", ids);
        } catch (Throwable ignored) { return "unavailable"; }
    }

    private static String clean(String value) {
        if (value == null) return "";
        String normalized = value.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        Matcher uuidMatcher = UUID_PATTERN.matcher(normalized);
        StringBuffer safe = new StringBuffer();
        while (uuidMatcher.find()) uuidMatcher.appendReplacement(safe,
                "uuidHash_" + hashIdentifier(uuidMatcher.group()));
        uuidMatcher.appendTail(safe);
        return redactLocalPath(safe.toString());
    }

    /** Stable per-log correlation token; never prints a raw player UUID into shareable diagnostics. */
    private static String hashIdentifier(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (Throwable ignored) { return "redacted"; }
    }

    /** Keep diagnostics shareable: report local paths by relative location / JAR basename only. */
    private static String redactLocalPath(String value) {
        if (value == null) return "";
        String result = value;
        try {
            String gameDir = FMLPaths.GAMEDIR.get().toAbsolutePath().normalize().toString();
            if (!gameDir.isBlank()) result = result.replace(gameDir, "<game-dir>")
                    .replace(gameDir.replace('\\', '/'), "<game-dir>");
        } catch (Throwable ignored) { }
        return result.replaceAll("(?i)([A-Z]:\\\\Users\\\\)[^\\\\/\" ]+", "$1<redacted-user>");
    }
    private static String fmt(double value) { return String.format(Locale.ROOT, "%.3f", value); }

    private static void write(String kind, String message) {
        String line = "[AliceMOD-CROSSMOD] [" + kind + "] " + message;
        LOGGER.info(line);
        synchronized (FILE_LOCK) {
            try {
                Files.createDirectories(LOG_FILE.getParent());
                Files.writeString(LOG_FILE, line + System.lineSeparator(), StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (Throwable failure) {
                LOGGER.error("[AliceMOD-CROSSMOD] Could not append diagnostic log: {}", failure.toString());
            }
        }
    }
}
