package net.teramods.alicemod.config;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModLoadingContext;

public final class AliceConfig {
    private AliceConfig() {}
    public static final ForgeConfigSpec COMMON_SPEC;
    public static final ForgeConfigSpec CLIENT_SPEC;
    public static final ForgeConfigSpec.IntValue MAX_LEVEL;
    public static final ForgeConfigSpec.DoubleValue LEVEL_GROWTH_MULTIPLIER;
    public static final ForgeConfigSpec.DoubleValue CRIT_RATE_PER_POINT;
    public static final ForgeConfigSpec.DoubleValue DODGE_RATE_PER_POINT;
    public static final ForgeConfigSpec.DoubleValue MAX_CRIT_CHANCE;
    public static final ForgeConfigSpec.DoubleValue MAX_DODGE_CHANCE;
    public static final ForgeConfigSpec.DoubleValue GACHA_ALICE_CHANCE;
    public static final ForgeConfigSpec.IntValue EX_RANGE;
    public static final ForgeConfigSpec.DoubleValue EX_WIDTH;
    public static final ForgeConfigSpec.IntValue EX_COOLDOWN_SECONDS;
    public static final ForgeConfigSpec.IntValue RANGED_COOLDOWN_SECONDS;
    public static final ForgeConfigSpec.IntValue GRAVE_COOLDOWN_MINUTES;
    public static final ForgeConfigSpec.BooleanValue SHADERS_ENABLED;
    public static final ForgeConfigSpec.IntValue VFX_QUALITY;
    public static final ForgeConfigSpec.BooleanValue TABLET_DIAGNOSTICS_ENABLED;
    public static final ForgeConfigSpec.BooleanValue SUMMON_PIPELINE_DIAGNOSTICS_ENABLED;
    public static final ForgeConfigSpec.BooleanValue CROSSMOD_DIAGNOSTICS_ENABLED;
    public static final ForgeConfigSpec.BooleanValue STARTUP_TRANSFORMER_PROBE_ENABLED;
    public static final ForgeConfigSpec.BooleanValue RUNTIME_AGENT_AUDIT_ENABLED;
    /** Legacy compatibility key; runtime Attach is permanently disabled. */
    public static final ForgeConfigSpec.BooleanValue AEGIS_JAVA_AGENT_AUTO_ATTACH_ENABLED;
    public static final ForgeConfigSpec.BooleanValue AEGIS_ATTRIBUTION_DIAGNOSTICS_ENABLED;
    public static final ForgeConfigSpec.BooleanValue TOMBSTONE_DIAGNOSTICS_ENABLED;
    public static final ForgeConfigSpec.BooleanValue PERFORMANCE_DIAGNOSTICS_ENABLED;
    public static final ForgeConfigSpec.IntValue PERFORMANCE_DIAGNOSTICS_WINDOW_TICKS;
    public static final ForgeConfigSpec.DoubleValue PERFORMANCE_DIAGNOSTICS_SLOW_TICK_MS;
    public static final ForgeConfigSpec.BooleanValue SOVEREIGN_DYNAMIC_DAMAGE_COMPILER_ENABLED;
    /** Opt-in identity/origin capture for vanilla and third-party mob spawns. */
    public static final ForgeConfigSpec.BooleanValue MANAGED_SPAWN_SYSTEM_ENABLED;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.push("student_growth");
        MAX_LEVEL = b.comment("Maximum Alice level").defineInRange("maxLevel", 90, 1, 1000);
        LEVEL_GROWTH_MULTIPLIER = b.comment("Multiplier applied to level growth beyond level 1").defineInRange("levelGrowthMultiplier", 1.0, 0.0, 100.0);
        b.pop();
        b.push("combat");
        CRIT_RATE_PER_POINT = b.defineInRange("critRatePerPoint", 0.001, 0.0, 0.05);
        DODGE_RATE_PER_POINT = b.defineInRange("dodgeRatePerPoint", 0.0005, 0.0, 0.05);
        MAX_CRIT_CHANCE = b.defineInRange("maxCritChance", 0.75, 0.0, 1.0);
        MAX_DODGE_CHANCE = b.defineInRange("maxDodgeChance", 0.65, 0.0, 1.0);
        EX_RANGE = b.defineInRange("exRangeBlocks", 200, 1, 512);
        EX_WIDTH = b.defineInRange("exWidthBlocks", 8.0, 1.0, 32.0);
        EX_COOLDOWN_SECONDS = b.defineInRange("exCooldownSeconds", 180, 1, 3600);
        RANGED_COOLDOWN_SECONDS = b.defineInRange("rangedCooldownAfterAnimationSeconds", 1, 0, 30);
        b.pop();
        b.push("progression");
        GACHA_ALICE_CHANCE = b.defineInRange("gachaAliceChance", 0.025, 0.0001, 1.0);
        GRAVE_COOLDOWN_MINUTES = b.defineInRange("graveRecoveryCooldownMinutes", 30, 0, 1440);
        b.pop();
        b.push("spawn_management");
        MANAGED_SPAWN_SYSTEM_ENABLED = b.comment(
                "Enable AliceMOD's optional managed-spawn identity/origin capture for vanilla and third-party mobs. " +
                "Disabled by default. When false, this feature alone is inactive; normal Minecraft/Forge spawning is unchanged.")
                .define("enableManagedSpawnSystem", false);
        b.pop();
        b.push("sovereign_runtime");
        SOVEREIGN_DYNAMIC_DAMAGE_COMPILER_ENABLED = b.comment("Compile immutable AliceMOD damage plans with bounded Java 17 hidden classes. Falls back to normal Java arithmetic on any failure.")
                .define("enableDynamicDamagePlanCompiler", true);
        b.pop();
        b.push("diagnostics");
        SUMMON_PIPELINE_DIAGNOSTICS_ENABLED = b.comment("Enable verbose Alice summon/render diagnostics and synchronous debug-file output. Off by default.")
                .define("enableSummonPipelineDiagnostics", false);
        CROSSMOD_DIAGNOSTICS_ENABLED = b.comment("Enable sampled cross-mod call-stack and impact trace output. Off by default.")
                .define("enableCrossModDiagnostics", false);
        STARTUP_TRANSFORMER_PROBE_ENABLED = b.comment("Inspect loader transformation-service resources at startup. Off by default.")
                .define("enableStartupTransformerProbe", false);
        RUNTIME_AGENT_AUDIT_ENABLED = b.comment("Inspect JVM agent hints and mod JAR contents during server startup. Off by default; may take noticeable time.")
                .define("enableRuntimeAgentAudit", false);
        AEGIS_JAVA_AGENT_AUTO_ATTACH_ENABLED = b.comment("Legacy compatibility only. Dynamic Java Agent attach and helper-process launch are disabled; use a JVM startup -javaagent argument for optional class observation.")
                .define("enableAegisJavaAgentAutoAttach", false);
        AEGIS_ATTRIBUTION_DIAGNOSTICS_ENABLED = b.comment("Write per-identity foreign-JAR attribution warnings. Blocking remains active when this is false.")
                .define("enableAegisAttributionDiagnostics", false);
        TOMBSTONE_DIAGNOSTICS_ENABLED = b.comment("Write one warning for every newly committed Sovereign instance tombstone. Tombstone enforcement remains active when this is false.")
                .define("enableTombstoneDiagnostics", false);
        PERFORMANCE_DIAGNOSTICS_ENABLED = b.comment("Continuously sample server tick time and collect a bounded entity/GC census when lag is detected. Off by default; enable only while troubleshooting.")
                .define("enablePerformanceDiagnostics", false);
        PERFORMANCE_DIAGNOSTICS_WINDOW_TICKS = b.comment("Number of server ticks in each performance sample window.")
                .defineInRange("performanceDiagnosticsWindowTicks", 100, 20, 1200);
        PERFORMANCE_DIAGNOSTICS_SLOW_TICK_MS = b.comment("Average server tick duration in milliseconds that triggers a lag investigation report.")
                .defineInRange("performanceDiagnosticsSlowTickMs", 50.0D, 20.0D, 1000.0D);
        b.pop();
        COMMON_SPEC = b.build();

        ForgeConfigSpec.Builder c = new ForgeConfigSpec.Builder();
        c.push("visuals");
        SHADERS_ENABLED = c.comment("Enable AliceMOD's optional multi-pass bloom post shader").define("enableAuroraShader", true);
        VFX_QUALITY = c.comment("Custom 3D VFX quality: 0=particles only, 1=low, 2=high, 3=ultra").defineInRange("vfxQuality", 2, 0, 3);
        c.pop();
        c.push("diagnostics");
        TABLET_DIAGNOSTICS_ENABLED = c.comment("Enable verbose tablet UI event logging and synchronous debug-file writes. Off by default.")
                .define("enableTabletDiagnostics", false);
        c.pop();
        CLIENT_SPEC = c.build();
    }
    public static void register() { /* specs are registered by AliceMOD */ }
}
