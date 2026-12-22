package net.teramods.alicemod.uecs;

import net.minecraftforge.common.ForgeConfigSpec;
import net.teramods.alicemod.uecs.model.UecsMonitorMode;

public final class UecsConfig {
    public static final ForgeConfigSpec COMMON_SPEC;
    public static final ForgeConfigSpec.BooleanValue ENABLED;
    public static final ForgeConfigSpec.EnumValue<UecsMonitorMode> MONITOR_MODE;
    public static final ForgeConfigSpec.IntValue MAX_RECORDS;
    public static final ForgeConfigSpec.IntValue HISTORY_LIMIT;
    public static final ForgeConfigSpec.IntValue JVM_SAMPLE_INTERVAL_TICKS;
    public static final ForgeConfigSpec.IntValue PERSIST_INTERVAL_TICKS;
    public static final ForgeConfigSpec.BooleanValue ENTITY_ADAPTER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue BLOCK_ENTITY_ADAPTER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue CLIENT_RENDER_ADAPTER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue NETWORK_ADAPTER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue STATIC_SCAN_ENABLED;
    public static final ForgeConfigSpec.BooleanValue PERSISTENCE_ADAPTER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue PRINCESS_ADAPTER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue AEGIS_ADAPTER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue SOVEREIGN_BLADE_ADAPTER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue MANAGER_ADAPTER_ENABLED;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.push("uecs");
        ENABLED = builder.comment("Enable UECS observational tracking. Existing AliceMOD protection systems do not depend on UECS.")
                .define("enabled", false);
        MONITOR_MODE = builder.comment("NORMAL=low overhead, DETAILED=extra bounded metadata, ANOMALY=reserved for anomaly-triggered sampling.")
                .defineEnum("monitorMode", UecsMonitorMode.NORMAL);
        MAX_RECORDS = builder.comment("Maximum number of cached presence records.")
                .defineInRange("maxPresenceRecords", 8192, 256, 65536);
        HISTORY_LIMIT = builder.comment("Maximum number of recent lifecycle events retained in memory.")
                .defineInRange("historyLimit", 2048, 128, 16384);
        JVM_SAMPLE_INTERVAL_TICKS = builder.comment("JVM metrics sampling interval; does not scan the heap or enumerate every loaded class.")
                .defineInRange("jvmSampleIntervalTicks", 100, 20, 1200);
        PERSIST_INTERVAL_TICKS = builder.comment("How often the bounded UECS diagnostic journal is checkpointed to SavedData.")
                .defineInRange("persistenceIntervalTicks", 600, 100, 6000);
        ENTITY_ADAPTER_ENABLED = builder.define("entityAdapterEnabled", true);
        BLOCK_ENTITY_ADAPTER_ENABLED = builder.define("blockEntityAdapterEnabled", true);
        CLIENT_RENDER_ADAPTER_ENABLED = builder.define("clientRenderAdapterEnabled", true);
        NETWORK_ADAPTER_ENABLED = builder.define("networkAdapterEnabled", true);
        STATIC_SCAN_ENABLED = builder.comment("Enable explicit UECS static JAR inventory scans. Off by default.").define("staticJarScanEnabled", false);
        PERSISTENCE_ADAPTER_ENABLED = builder.define("persistenceAdapterEnabled", true);
        PRINCESS_ADAPTER_ENABLED = builder.define("princessActorAdapterEnabled", true);
        AEGIS_ADAPTER_ENABLED = builder.define("aegisProtectionAdapterEnabled", true);
        SOVEREIGN_BLADE_ADAPTER_ENABLED = builder.define("sovereignBladeAdapterEnabled", true);
        MANAGER_ADAPTER_ENABLED = builder.define("knownManagerAdapterEnabled", true);
        builder.pop();
        COMMON_SPEC = builder.build();
    }

    private UecsConfig() { }
}
