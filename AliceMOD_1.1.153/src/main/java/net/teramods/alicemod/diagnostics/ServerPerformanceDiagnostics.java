package net.teramods.alicemod.diagnostics;

import com.sun.management.OperatingSystemMXBean;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;

/**
 * Low-overhead, always-on-by-default server lag observer.
 *
 * It records only tick wall time on the hot path. Entity census, per-type counts,
 * heap/GC information and process CPU are collected only after a slow window is
 * detected (or on a very infrequent healthy heartbeat). No gameplay state is read
 * or changed, and the anomaly census is capped so diagnostics cannot become an
 * unbounded second source of lag.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ServerPerformanceDiagnostics {
    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final int MAX_ENTITY_CENSUS = 8_000;
    private static final int HEALTHY_HEARTBEAT_WINDOWS = 12;
    private static final int REPORT_COOLDOWN_TICKS = 200;

    private static long tickStartNanos;
    private static long windowTotalNanos;
    private static long windowMaxNanos;
    private static int windowTicks;
    private static int slowTickCount;
    private static long lastLagReportTick = Long.MIN_VALUE;
    private static int healthyWindowsSinceReport;
    private static long lastGcCount = -1L;
    private static long lastGcTimeMs = -1L;

    /** Fixed-size, allocation-free subsystem timing buckets. */
    public enum Subsystem { AEGIS_CALLER_SCAN, WORLD_END_TICK, LINEAGE_PURGE, LINEAGE_SWEEP }
    private static final LongAdder[] SUBSYSTEM_NANOS = createAdders();
    private static final LongAdder[] SUBSYSTEM_CALLS = createAdders();
    private static final LongAdder[] SUBSYSTEM_WORK = createAdders();
    private static final AtomicLongArray SUBSYSTEM_MAX_NANOS = new AtomicLongArray(Subsystem.values().length);

    private static LongAdder[] createAdders() {
        LongAdder[] values = new LongAdder[Subsystem.values().length];
        for (int i = 0; i < values.length; i++) values[i] = new LongAdder();
        return values;
    }

    private ServerPerformanceDiagnostics() { }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        try { sampleServerTick(event); }
        catch (Throwable diagnosticFailure) {
            // Diagnostics must never interrupt or destabilize the server tick.
            tickStartNanos = 0L;
        }
    }

    private static void sampleServerTick(TickEvent.ServerTickEvent event) {
        if (event == null) return;
        if (!isEnabled()) {
            tickStartNanos = 0L;
            windowTotalNanos = 0L;
            windowMaxNanos = 0L;
            windowTicks = 0;
            slowTickCount = 0;
            drainSubsystemMetrics();
            return;
        }

        if (event.phase == TickEvent.Phase.START) {
            tickStartNanos = System.nanoTime();
            return;
        }

        if (tickStartNanos == 0L) return;
        long elapsed = Math.max(0L, System.nanoTime() - tickStartNanos);
        tickStartNanos = 0L;
        windowTotalNanos += elapsed;
        windowMaxNanos = Math.max(windowMaxNanos, elapsed);
        windowTicks++;
        if (elapsed >= (long) (getSlowTickThresholdMs() * NANOS_PER_MILLI)) slowTickCount++;

        int interval = getWindowTicks();
        if (windowTicks < interval) return;

        MinecraftServer server = event.getServer();
        long serverTick = server == null ? 0L : server.getTickCount();
        double averageMs = windowTicks == 0 ? 0.0D
                : (windowTotalNanos / (double) windowTicks) / NANOS_PER_MILLI;
        double maximumMs = windowMaxNanos / (double) NANOS_PER_MILLI;
        double slowThresholdMs = getSlowTickThresholdMs();
        boolean lagWindow = averageMs >= slowThresholdMs
                || maximumMs >= Math.max(150.0D, slowThresholdMs * 3.0D)
                || slowTickCount >= Math.max(3, windowTicks / 20);

        if (lagWindow && server != null
                && (lastLagReportTick == Long.MIN_VALUE || serverTick - lastLagReportTick >= REPORT_COOLDOWN_TICKS)) {
            String subsystemSummary = drainSubsystemMetrics();
            GcSnapshot gc = safeReadGcSnapshot();
            long gcCollections = lastGcCount < 0L ? 0L : Math.max(0L, gc.collections - lastGcCount);
            long gcTimeMs = lastGcTimeMs < 0L ? 0L : Math.max(0L, gc.collectionTimeMs - lastGcTimeMs);
            lastGcCount = gc.collections;
            lastGcTimeMs = gc.collectionTimeMs;
            WorldSnapshot world = safeCaptureWorld(server);
            double processCpu = readProcessCpuLoad();
            AliceMOD.LOGGER.warn(
                    "[AliceMOD-PerfDiag] slow server window: ticks={} avgMspt={} maxMspt={} slowTicks(>{}ms)={} " +
                            "tpsEstimate={} players={} entities={} dimensions={} kin={} topEntityTypes={} " +
                            "heapUsedMiB={} gcCollections={} gcTimeMs={} processCpu={} censusCapped={} " +
                            "subsystems={}",
                    windowTicks, oneDecimal(averageMs), oneDecimal(maximumMs), oneDecimal(slowThresholdMs), slowTickCount,
                    tpsEstimate(averageMs), world.players, world.totalEntities, world.dimensionSummary, world.kinCount,
                    world.topTypes, gc.heapUsedMiB, gcCollections, gcTimeMs,
                    processCpu < 0.0D ? "n/a" : oneDecimal(processCpu * 100.0D) + "%", world.capped, subsystemSummary);
            lastLagReportTick = serverTick;
            healthyWindowsSinceReport = 0;
        } else if (!lagWindow) {
            drainSubsystemMetrics();
            healthyWindowsSinceReport++;
            if (healthyWindowsSinceReport >= HEALTHY_HEARTBEAT_WINDOWS && server != null) {
                GcSnapshot gc = safeReadGcSnapshot();
                long gcCollections = lastGcCount < 0L ? 0L : Math.max(0L, gc.collections - lastGcCount);
                long gcTimeMs = lastGcTimeMs < 0L ? 0L : Math.max(0L, gc.collectionTimeMs - lastGcTimeMs);
                lastGcCount = gc.collections;
                lastGcTimeMs = gc.collectionTimeMs;
                AliceMOD.LOGGER.info(
                        "[AliceMOD-PerfDiag] healthy server baseline: ticks={} avgMspt={} maxMspt={} " +
                                "slowTicks(>{}ms)={} tpsEstimate={} players={} heapUsedMiB={} gcCollections={} gcTimeMs={}",
                        windowTicks, oneDecimal(averageMs), oneDecimal(maximumMs), oneDecimal(slowThresholdMs), slowTickCount,
                        tpsEstimate(averageMs), server.getPlayerList().getPlayerCount(), gc.heapUsedMiB, gcCollections, gcTimeMs);
                healthyWindowsSinceReport = 0;
            }
        }

        windowTotalNanos = 0L;
        windowMaxNanos = 0L;
        slowTickCount = 0;
        windowTicks = 0;
    }

    private static boolean isEnabled() {
        try { return AliceConfig.PERFORMANCE_DIAGNOSTICS_ENABLED.get(); }
        catch (Throwable configNotReady) { return true; }
    }

    private static int getWindowTicks() {
        try { return AliceConfig.PERFORMANCE_DIAGNOSTICS_WINDOW_TICKS.get(); }
        catch (Throwable configNotReady) { return 100; }
    }

    private static double getSlowTickThresholdMs() {
        try { return AliceConfig.PERFORMANCE_DIAGNOSTICS_SLOW_TICK_MS.get(); }
        catch (Throwable configNotReady) { return 50.0D; }
    }

    private static WorldSnapshot safeCaptureWorld(MinecraftServer server) {
        try { return captureWorld(server); }
        catch (Throwable failure) {
            return new WorldSnapshot(server == null ? 0 : safePlayerCount(server), -1, -1,
                    "unavailable:" + failure.getClass().getSimpleName(), "unavailable", true);
        }
    }

    private static int safePlayerCount(MinecraftServer server) {
        try { return server.getPlayerList().getPlayerCount(); }
        catch (Throwable ignored) { return -1; }
    }

    private static WorldSnapshot captureWorld(MinecraftServer server) {
        int total = 0;
        int kin = 0;
        int inspected = 0;
        boolean capped = false;
        List<String> dimensions = new ArrayList<>();
        Map<String, Integer> typeCounts = new HashMap<>();

        outer:
        for (ServerLevel level : server.getAllLevels()) {
            int dimensionCount = 0;
            for (Entity entity : level.getAllEntities()) {
                if (inspected >= MAX_ENTITY_CENSUS) {
                    capped = true;
                    break outer;
                }
                inspected++;
                dimensionCount++;
                total++;
                if (entity.getType() == AliceMOD.RECONSTRUCTED_KIN.get()) kin++;
                ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                if (key != null) typeCounts.merge(key.toString(), 1, Integer::sum);
            }
            dimensions.add(level.dimension().location() + "=" + dimensionCount);
        }

        String topTypes = typeCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                .limit(8)
                .map(entry -> entry.getKey() + ":" + entry.getValue())
                .reduce((left, right) -> left + "," + right)
                .orElse("none");
        return new WorldSnapshot(server.getPlayerList().getPlayerCount(), total, kin,
                String.join(";", dimensions), topTypes, capped);
    }

    private static GcSnapshot safeReadGcSnapshot() {
        try { return readGcSnapshot(); }
        catch (Throwable unavailable) { return new GcSnapshot(0L, 0L, -1L); }
    }

    private static GcSnapshot readGcSnapshot() {
        long count = 0L;
        long timeMs = 0L;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            long beanCount = bean.getCollectionCount();
            long beanTime = bean.getCollectionTime();
            if (beanCount > 0L) count += beanCount;
            if (beanTime > 0L) timeMs += beanTime;
        }
        long used = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        return new GcSnapshot(count, timeMs, Math.max(0L, used / (1024L * 1024L)));
    }

    /** Returns 0 when timing is disabled, allowing callers to avoid a second config read. */
    public static long beginSubsystemTiming() {
        return isEnabled() ? System.nanoTime() : 0L;
    }

    /** Safe to call from gameplay finally blocks; diagnostic failures never escape into gameplay. */
    public static void endSubsystemTiming(Subsystem subsystem, long startedNanos, long workUnits) {
        if (startedNanos <= 0L || subsystem == null) return;
        try {
            long elapsed = Math.max(0L, System.nanoTime() - startedNanos);
            int index = subsystem.ordinal();
            SUBSYSTEM_NANOS[index].add(elapsed);
            SUBSYSTEM_CALLS[index].increment();
            SUBSYSTEM_WORK[index].add(Math.max(0L, workUnits));
            long current;
            while (elapsed > (current = SUBSYSTEM_MAX_NANOS.get(index))
                    && !SUBSYSTEM_MAX_NANOS.compareAndSet(index, current, elapsed)) { }
        } catch (Throwable ignored) { }
    }

    private static String drainSubsystemMetrics() {
        try {
            StringBuilder summary = new StringBuilder(160);
            for (Subsystem subsystem : Subsystem.values()) {
                int index = subsystem.ordinal();
                long calls = SUBSYSTEM_CALLS[index].sumThenReset();
                long nanos = SUBSYSTEM_NANOS[index].sumThenReset();
                long work = SUBSYSTEM_WORK[index].sumThenReset();
                long maxNanos = SUBSYSTEM_MAX_NANOS.getAndSet(index, 0L);
                if (calls == 0L) continue;
                if (summary.length() > 0) summary.append(';');
                summary.append(subsystem.name()).append("{calls=").append(calls)
                        .append(",totalMs=").append(oneDecimal(nanos / (double) NANOS_PER_MILLI))
                        .append(",maxMs=").append(oneDecimal(maxNanos / (double) NANOS_PER_MILLI))
                        .append(",work=").append(work).append('}');
            }
            return summary.length() == 0 ? "none" : summary.toString();
        } catch (Throwable ignored) { return "unavailable"; }
    }

    private static double readProcessCpuLoad() {
        try {
            java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof OperatingSystemMXBean extended) return extended.getProcessCpuLoad();
        } catch (Throwable ignored) { }
        return -1.0D;
    }

    private static String tpsEstimate(double averageMs) {
        if (averageMs <= 0.0D) return "n/a";
        return oneDecimal(Math.min(20.0D, 1000.0D / averageMs));
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        tickStartNanos = 0L;
        windowTotalNanos = 0L;
        windowMaxNanos = 0L;
        windowTicks = 0;
        slowTickCount = 0;
        lastLagReportTick = Long.MIN_VALUE;
        healthyWindowsSinceReport = 0;
        lastGcCount = -1L;
        lastGcTimeMs = -1L;
        for (int i = 0; i < Subsystem.values().length; i++) {
            SUBSYSTEM_NANOS[i].reset();
            SUBSYSTEM_CALLS[i].reset();
            SUBSYSTEM_WORK[i].reset();
            SUBSYSTEM_MAX_NANOS.set(i, 0L);
        }
    }

    private record GcSnapshot(long collections, long collectionTimeMs, long heapUsedMiB) { }
    private record WorldSnapshot(int players, int totalEntities, int kinCount,
                                 String dimensionSummary, String topTypes, boolean capped) { }
}
