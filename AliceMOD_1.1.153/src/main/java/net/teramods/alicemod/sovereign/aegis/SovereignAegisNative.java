package net.teramods.alicemod.sovereign.aegis;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

/** Optional JNI fingerprint accelerator. Java SHA-256 remains the authoritative integrity check. */
public final class SovereignAegisNative {
    private static volatile boolean loaded;
    private static volatile String status = "NOT_INITIALIZED";
    private static volatile String resourceName = "";

    private SovereignAegisNative() { }

    public static synchronized boolean initialize() {
        if (loaded) return true;
        if (!"NOT_INITIALIZED".equals(status)) return false;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = normalizeArch(System.getProperty("os.arch", ""));
        String platform;
        String extension;
        if (os.contains("win")) { platform = "windows-" + arch; extension = ".dll"; }
        else if (os.contains("linux")) { platform = "linux-" + arch; extension = ".so"; }
        else if (os.contains("mac")) { platform = "macos-" + arch; extension = ".dylib"; }
        else { status = "UNAVAILABLE:UNSUPPORTED_OS"; return false; }

        String name = "alicemod_aegis" + extension;
        String resource = "/native/" + platform + "/" + name;
        resourceName = resource;
        try (InputStream input = SovereignAegisNative.class.getResourceAsStream(resource)) {
            if (input == null) {
                status = "UNAVAILABLE:EMBEDDED_BINARY_NOT_BUILT";
                return false;
            }
            byte[] bytes = input.readAllBytes();
            if (bytes.length < 128 || bytes.length > 32 * 1024 * 1024) {
                status = "UNAVAILABLE:INVALID_BINARY_SIZE";
                return false;
            }
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            java.util.Map<String, String> packagedHashes = SovereignAegisRuntimeIntegrity.expectedHashes();
            String expectedDigest = packagedHashes.get("native/" + platform + "/" + name);
            if (!packagedHashes.isEmpty() && (expectedDigest == null || !expectedDigest.equalsIgnoreCase(digest))) {
                status = "UNAVAILABLE:EMBEDDED_NATIVE_HASH_MISMATCH";
                return false;
            }
            Path directory = Path.of(System.getProperty("java.io.tmpdir"), "alicemod-aegis", digest.substring(0, 20));
            Files.createDirectories(directory);
            Path library = directory.resolve(name);
            boolean existingVerified = false;
            if (Files.isRegularFile(library) && Files.size(library) == bytes.length) {
                byte[] existing = Files.readAllBytes(library);
                String existingDigest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(existing));
                existingVerified = digest.equals(existingDigest);
            }
            if (!existingVerified) {
                Path temporary = directory.resolve(name + ".tmp");
                Files.write(temporary, bytes);
                String stagedDigest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(temporary)));
                if (!digest.equals(stagedDigest)) {
                    Files.deleteIfExists(temporary);
                    status = "UNAVAILABLE:EXTRACTED_NATIVE_HASH_MISMATCH";
                    return false;
                }
                try { Files.move(temporary, library, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
                catch (IOException unsupportedAtomicMove) { Files.move(temporary, library, StandardCopyOption.REPLACE_EXISTING); }
            }
            System.load(library.toAbsolutePath().toString());
            loaded = true;
            status = "NORMAL:JNI_FINGERPRINT_ACTIVE";
            return true;
        } catch (Throwable failure) {
            status = "UNAVAILABLE:" + failure.getClass().getSimpleName();
            return false;
        }
    }

    public static long fingerprint(byte[] bytes) {
        if (bytes == null) return 0L;
        long javaValue = javaFingerprint(bytes);
        if (loaded) {
            try {
                long nativeValue = nativeFingerprint(bytes);
                if (nativeValue == javaValue) return nativeValue;
                loaded = false;
                status = "DEGRADED:JNI_HASH_MISMATCH_JAVA_FALLBACK";
            } catch (Throwable ignored) {
                loaded = false;
                status = "DEGRADED:JNI_CALL_FAILED_JAVA_FALLBACK";
            }
        }
        return javaValue;
    }

    private static long javaFingerprint(byte[] bytes) {
        long value = 0xcbf29ce484222325L;
        for (byte item : bytes) {
            value ^= item & 0xffL;
            value *= 0x100000001b3L;
        }
        return value;
    }

    public static boolean isLoaded() { return loaded; }
    public static String status() { return status; }
    public static String resourceName() { return resourceName; }

    private static String normalizeArch(String value) {
        String arch = value.toLowerCase(Locale.ROOT).replace('-', '_');
        if (arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64")) return "x86_64";
        if (arch.equals("aarch64") || arch.equals("arm64")) return "aarch64";
        return arch;
    }

    private static native long nativeFingerprint(byte[] bytes);
}
