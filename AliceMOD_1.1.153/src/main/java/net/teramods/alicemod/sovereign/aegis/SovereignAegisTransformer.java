package net.teramods.alicemod.sovereign.aegis;

import java.lang.instrument.ClassFileTransformer;
import java.security.MessageDigest;
import java.security.ProtectionDomain;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Read-only transformer: records the bytes presented to the JVM for AliceMOD classes and never rewrites them. */
public final class SovereignAegisTransformer implements ClassFileTransformer {
    private static final int MAX_CLASSES = 512;
    private static final Map<String, String> FINGERPRINTS = new ConcurrentHashMap<>();
    private static final AtomicLong OBSERVED = new AtomicLong();
    private static final Map<String, String> REDEFINITION_MISMATCHES = new ConcurrentHashMap<>();

    @Override
    public byte[] transform(Module module, ClassLoader loader, String className,
                            Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
                            byte[] classfileBuffer) {
        if (className == null || classfileBuffer == null
                || !className.startsWith("net/teramods/alicemod/")) return null;
        if (FINGERPRINTS.size() < MAX_CLASSES || FINGERPRINTS.containsKey(className)) {
            try {
                String digest = HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(classfileBuffer));
                String previous = FINGERPRINTS.putIfAbsent(className, digest);
                if (previous != null && !previous.equals(digest)) {
                    REDEFINITION_MISMATCHES.putIfAbsent(className, previous + " -> " + digest);
                }
            } catch (Throwable ignored) { /* Diagnostics must not affect class loading. */ }
        }
        long observed = OBSERVED.incrementAndGet();
        if (observed <= 8L || (observed & 15L) == 0L) {
            // Process-wide property is the bridge between the JVM system-loader Agent and Forge's mod loader.
            System.setProperty("alicemod.sovereign.aegis.agent.observed", Long.toString(observed));
        }
        return null;
    }

    public static long observedClassDefinitions() { return OBSERVED.get(); }
    public static Map<String, String> snapshotFingerprints() { return Map.copyOf(FINGERPRINTS); }
    public static Map<String, String> redefinitionMismatches() { return Map.copyOf(REDEFINITION_MISMATCHES); }

    /** Compare observed pre-definition bytes against the packaged build manifest. */
    public static Map<String, String> compareWithManifest() {
        Map<String, String> expected = SovereignAegisRuntimeIntegrity.expectedHashes();
        java.util.LinkedHashMap<String, String> mismatches = new java.util.LinkedHashMap<>(REDEFINITION_MISMATCHES);
        FINGERPRINTS.forEach((className, actual) -> {
            String packaged = expected.get(className + ".class");
            if (packaged != null && !packaged.equals(actual)) {
                mismatches.putIfAbsent(className, "PACKAGED=" + packaged + ",LOADED=" + actual);
            }
        });
        return Map.copyOf(mismatches);
    }
}
