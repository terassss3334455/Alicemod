package net.teramods.alicemod.sovereign.aegis;

import java.lang.instrument.Instrumentation;
import java.time.Instant;

/** Optional JVM-startup Java Agent. It only observes AliceMOD class definitions and never transforms foreign code. */
public final class SovereignAegisAgent {
    private static volatile Instrumentation instrumentation;
    private static volatile boolean transformerInstalled;

    private SovereignAegisAgent() { }

    /** Loaded only by the JVM at startup via -javaagent; no runtime attach entry point exists. */
    public static void premain(String arguments, Instrumentation value) { activate("PREMAIN", value); }

    private static synchronized void activate(String mode, Instrumentation value) {
        if (value == null) {
            System.setProperty("alicemod.sovereign.aegis.agent.failure", "NO_INSTRUMENTATION_INSTANCE");
            return;
        }
        try {
            if (!transformerInstalled) {
                value.addTransformer(new SovereignAegisTransformer(), value.isRetransformClassesSupported());
                transformerInstalled = true;
            }
            instrumentation = value;
            System.setProperty("alicemod.sovereign.aegis.agent.active", "true");
            System.setProperty("alicemod.sovereign.aegis.agent.mode", mode);
            System.setProperty("alicemod.sovereign.aegis.agent.startedAt", Instant.now().toString());
            System.setProperty("alicemod.sovereign.aegis.agent.retransform", Boolean.toString(value.isRetransformClassesSupported()));
            System.setProperty("alicemod.sovereign.aegis.agent.failure", "");
            System.setProperty("alicemod.sovereign.aegis.agent.attach.state", "PREMAIN_ACTIVE");
        } catch (Throwable failure) {
            instrumentation = null;
            transformerInstalled = false;
            System.setProperty("alicemod.sovereign.aegis.agent.active", "false");
            System.setProperty("alicemod.sovereign.aegis.agent.failure", failure.getClass().getSimpleName());
            System.setProperty("alicemod.sovereign.aegis.agent.attach.state", "FAILED:" + failure.getClass().getSimpleName());
        }
    }

    /** System properties bridge startup-Agent status to Forge's mod loader. */
    public static boolean isActive() {
        return instrumentation != null
                || "true".equalsIgnoreCase(System.getProperty("alicemod.sovereign.aegis.agent.active", "false"));
    }
}
