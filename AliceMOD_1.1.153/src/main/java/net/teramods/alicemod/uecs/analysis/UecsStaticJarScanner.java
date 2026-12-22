package net.teramods.alicemod.uecs.analysis;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Safe top-level JAR inventory. It parses class headers, declared fields/methods and
 * constant-pool reference counts without defining classes, reflecting into mods, or
 * executing bytecode. Method bodies/call edges and live transformer history are not inferred.
 */
public final class UecsStaticJarScanner {
    private static final int MAX_JARS = 1024;
    private static final int MAX_ENTRIES_PER_JAR = 250_000;
    private static final int MAX_TOTAL_ENTRIES = 2_000_000;
    private static final int MAX_TOTAL_CLASS_METADATA = 100_000;
    private static final int MAX_SAMPLE_CLASSES = 256;
    private static final long MAX_MODS_TOML_BYTES = 1_048_576L;
    private static final Pattern MOD_ID = Pattern.compile("(?m)^\\s*modId\\s*=\\s*\\\"([a-zA-Z0-9_.-]+)\\\"");

    private UecsStaticJarScanner() { }

    public static UecsStaticScanSnapshot scan(Path modsDirectory) {
        int scanned = 0, unreadable = 0, modsToml = 0, mixinJars = 0, serviceJars = 0, nestedJars = 0;
        long classes = 0L, fields = 0L, methods = 0L, methodRefs = 0L, fieldRefs = 0L;
        Set<String> modIds = new LinkedHashSet<>();
        List<String> samples = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int totalEntries = 0;
        int parsedClassMetadata = 0;
        if (modsDirectory == null || !Files.isDirectory(modsDirectory)) {
            warnings.add("mods directory unavailable; no JARs scanned");
            return new UecsStaticScanSnapshot(System.currentTimeMillis(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    List.of(), List.of(), warnings);
        }
        List<Path> jars;
        try (var stream = Files.list(modsDirectory)) {
            jars = stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))
                    .sorted().limit(MAX_JARS).toList();
        } catch (IOException failure) {
            warnings.add("could not enumerate mods directory: " + failure.getClass().getSimpleName());
            return new UecsStaticScanSnapshot(System.currentTimeMillis(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    List.of(), List.of(), warnings);
        }
        for (Path path : jars) {
            if (totalEntries >= MAX_TOTAL_ENTRIES) {
                warnings.add("global JAR entry scan cap reached; remaining JARs were not inspected");
                break;
            }
            scanned++;
            try (JarFile jar = new JarFile(path.toFile(), false)) {
                boolean hasModsToml = false, hasMixin = false, hasService = false;
                Enumeration<JarEntry> entries = jar.entries();
                int visited = 0;
                while (entries.hasMoreElements() && visited++ < MAX_ENTRIES_PER_JAR
                        && totalEntries++ < MAX_TOTAL_ENTRIES) {
                    JarEntry entry = entries.nextElement();
                    if (entry.isDirectory()) continue;
                    String name = entry.getName();
                    if (name.endsWith(".class")) {
                        classes++;
                        if (parsedClassMetadata < MAX_TOTAL_CLASS_METADATA && !name.equals("module-info.class")
                                && entry.getSize() > 0 && entry.getSize() <= 16L * 1024L * 1024L) {
                            try (InputStream in = jar.getInputStream(entry)) {
                                UecsClassMetadata metadata = UecsClassFileReader.read(in.readNBytes(16 * 1024 * 1024));
                                parsedClassMetadata++;
                                fields += metadata.fieldCount();
                                methods += metadata.methodCount();
                                methodRefs += metadata.methodReferenceCount();
                                fieldRefs += metadata.fieldReferenceCount();
                                if (samples.size() < MAX_SAMPLE_CLASSES) {
                                    samples.add(jar.getName().substring(jar.getName().lastIndexOf('/') + 1)
                                            + "!" + metadata.className() + " extends " + metadata.superName()
                                            + " interfaces=" + metadata.interfaces()
                                            + " fields=" + metadata.fieldCount() + " methods=" + metadata.methodCount());
                                    for (String member : metadata.memberSamples()) {
                                        if (samples.size() < MAX_SAMPLE_CLASSES) samples.add("  " + member);
                                    }
                                }
                            } catch (Throwable parseFailure) {
                                if (warnings.size() < 64) warnings.add("class metadata parse failed: " + name
                                        + " (" + parseFailure.getClass().getSimpleName() + ")");
                            }
                        }
                    } else if (name.endsWith(".jar") && name.startsWith("META-INF/jarjar/")) {
                        nestedJars++;
                    } else if (name.equals("META-INF/mods.toml")) {
                        hasModsToml = true;
                        if (entry.getSize() >= 0 && entry.getSize() <= MAX_MODS_TOML_BYTES) {
                            try (InputStream in = jar.getInputStream(entry)) {
                                String toml = new String(in.readNBytes((int) MAX_MODS_TOML_BYTES), StandardCharsets.UTF_8);
                                Matcher matcher = MOD_ID.matcher(toml);
                                while (matcher.find()) modIds.add(matcher.group(1));
                            }
                        }
                    } else if (name.endsWith(".mixins.json") || name.contains("mixin") && name.endsWith(".json")) {
                        hasMixin = true;
                    } else if (name.startsWith("META-INF/services/")) {
                        hasService = true;
                    }
                }
                if (visited > MAX_ENTRIES_PER_JAR) warnings.add("per-JAR entry scan capped: " + path.getFileName());
                if (parsedClassMetadata >= MAX_TOTAL_CLASS_METADATA) warnings.add("class metadata scan cap reached at " + MAX_TOTAL_CLASS_METADATA);
                if (hasModsToml) modsToml++;
                if (hasMixin) mixinJars++;
                if (hasService) serviceJars++;
            } catch (Throwable failure) {
                unreadable++;
                if (warnings.size() < 64) warnings.add(path.getFileName() + ": " + failure.getClass().getSimpleName());
            }
        }
        return new UecsStaticScanSnapshot(System.currentTimeMillis(), scanned, unreadable, classes,
                fields, methods, methodRefs, fieldRefs, modsToml, mixinJars, serviceJars, nestedJars,
                new ArrayList<>(modIds), samples, warnings);
    }
}
