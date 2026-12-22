package net.teramods.alicemod.sovereign;

import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;

import java.util.concurrent.atomic.AtomicBoolean;

/** Name-independent diagnostics for AliceMOD's authority loop. */
public final class SovereignStartupDiagnostics {
    private static final AtomicBoolean INSPECTED = new AtomicBoolean();
    private static final AtomicBoolean FIRST_AUTHORITY_TICK = new AtomicBoolean();
    private static volatile long lastAuthorityTick = Long.MIN_VALUE;

    private SovereignStartupDiagnostics() { }

    /** Retains the old lifecycle entry point but performs no third-party class/JAR probing. */
    public static void inspectEarlyTransformers() {
        if (!AliceConfig.STARTUP_TRANSFORMER_PROBE_ENABLED.get()) return;
        if (INSPECTED.compareAndSet(false, true)) {
            AliceMOD.LOGGER.info("[AliceMOD-SOVEREIGN] Name-independent attack and authority paths enabled; "
                    + "no third-party service or implementation-name scan is performed.");
        }
    }

    public static void recordAuthorityTick(long tick) {
        if (!AliceConfig.STARTUP_TRANSFORMER_PROBE_ENABLED.get()) return;
        lastAuthorityTick = tick;
        if (FIRST_AUTHORITY_TICK.compareAndSet(false, true)) {
            AliceMOD.LOGGER.info("[AliceMOD-SOVEREIGN] Authority loop online; server tick={}, inline Actor clock=true", tick);
        }
    }

    public static long lastAuthorityTick() { return lastAuthorityTick; }
}
