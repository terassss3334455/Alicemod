package net.teramods.alicemod.sovereign.aegis;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Verifies build-time SHA-256 fingerprints for the AliceMOD protection core,
 * declared Mixins and critical embedded resources. This is integrity detection,
 * not a claim that code inside the same JVM can resist arbitrary native/JVMTI writes.
 */
public final class SovereignAegisRuntimeIntegrity {
    private static final String MANIFEST = "META-INF/alicemod-aegis.sha256";
    private static volatile Map<String, String> expected;
    private static volatile String manifestState = "NOT_CHECKED";

    private SovereignAegisRuntimeIntegrity() { }

    public static synchronized Map<String, String> expectedHashes() {
        if (expected != null) return expected;
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        ClassLoader loader = SovereignAegisRuntimeIntegrity.class.getClassLoader();
        if (loader == null) {
            manifestState = "UNAVAILABLE:NO_MOD_CLASSLOADER";
            expected = Map.of();
            return expected;
        }
        try (InputStream input = loader.getResourceAsStream(MANIFEST)) {
            if (input == null) {
                manifestState = "UNAVAILABLE:BUILD_MANIFEST_NOT_PACKAGED";
                expected = Map.of();
                return expected;
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                int count = 0;
                while ((line = reader.readLine()) != null) {
                    String value = line.trim();
                    if (value.isEmpty() || value.startsWith("#")) continue;
                    String[] parts = value.split("\\s+", 2);
                    if (parts.length != 2 || !parts[0].matches("[0-9a-fA-F]{64}")) {
                        throw new IllegalStateException("Malformed integrity entry");
                    }
                    String path = parts[1].trim();
                    if (!isAllowedPath(path) || values.putIfAbsent(path, parts[0].toLowerCase()) != null) {
                        throw new IllegalStateException("Invalid or duplicate integrity path");
                    }
                    if (++count > 512) throw new IllegalStateException("Integrity manifest exceeds entry limit");
                }
            }
            if (values.isEmpty()) throw new IllegalStateException("Integrity manifest is empty");
            manifestState = "AVAILABLE:" + values.size();
            expected = Map.copyOf(values);
            return expected;
        } catch (Throwable failure) {
            manifestState = "FAILED:" + failure.getClass().getSimpleName();
            expected = Map.of();
            return expected;
        }
    }

    public static Result verify() {
        Map<String, String> hashes = expectedHashes();
        if (hashes.isEmpty()) return new Result(false, 0, List.of(manifestState));
        ArrayList<String> failures = new ArrayList<>();
        ClassLoader loader = SovereignAegisRuntimeIntegrity.class.getClassLoader();
        int checked = 0;
        for (Map.Entry<String, String> entry : hashes.entrySet()) {
            try (InputStream input = loader.getResourceAsStream(entry.getKey())) {
                if (input == null) {
                    failures.add("MISSING:" + entry.getKey());
                    continue;
                }
                byte[] bytes = readBounded(input, 32 * 1024 * 1024);
                String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                checked++;
                if (!MessageDigest.isEqual(actual.getBytes(StandardCharsets.US_ASCII),
                        entry.getValue().getBytes(StandardCharsets.US_ASCII))) {
                    failures.add("HASH_MISMATCH:" + entry.getKey());
                }
            } catch (Throwable failure) {
                failures.add("VERIFY_ERROR:" + entry.getKey() + ":" + failure.getClass().getSimpleName());
            }
        }
        return new Result(true, checked, List.copyOf(failures));
    }

    private static byte[] readBounded(InputStream input, int maxBytes) throws Exception {
        byte[] bytes = input.readNBytes(maxBytes + 1);
        if (bytes.length > maxBytes) throw new IllegalStateException("Integrity resource exceeds size limit");
        return bytes;
    }

    private static boolean isAllowedPath(String path) {
        if (path.isBlank() || path.startsWith("/") || path.contains("..") || path.contains("\\")) return false;
        if (path.startsWith("net/teramods/alicemod/prelaunch/")) return false;
        return path.startsWith("net/teramods/alicemod/")
                || path.startsWith("assets/alicemod/")
                || path.startsWith("native/")
                || path.equals("alicemod.mixins.json")
                || path.equals("META-INF/mods.toml");
    }

    public static String manifestState() { expectedHashes(); return manifestState; }

    public record Result(boolean manifestAvailable, int checkedEntries, List<String> failures) {
        public Result {
            failures = failures == null ? List.of() : List.copyOf(failures);
        }
        public boolean valid() { return manifestAvailable && failures.isEmpty() && checkedEntries > 0; }
        public String summary() {
            if (!manifestAvailable) return failures.isEmpty() ? "MANIFEST_UNAVAILABLE" : failures.get(0);
            return valid() ? "OK:" + checkedEntries : "FAIL:" + failures;
        }
    }
}
