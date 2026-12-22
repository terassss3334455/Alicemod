package net.teramods.alicemod.uecs;

import java.util.List;

/** Evidence-based boundary report. UNKNOWN/UNSUPPORTED features are never reported as completed. */
public final class UecsCapabilityMatrix {
    private UecsCapabilityMatrix() { }

    public static List<String> lines() {
        return List.of(
                "ModLauncher / Coremod / Transformer enumeration: PARTIAL; runtime launcher classes and startup arguments are sampled, complete transformer registry/order is not exposed by this ordinary MOD",
                "Java Instrumentation / ClassFileTransformer: UNAVAILABLE without an approved startup -javaagent",
                "JVMTI: UNAVAILABLE to an ordinary Forge MOD",
                "JMX runtime metrics: AVAILABLE (sampled class/thread/memory/GC counters plus targeted liveness checks for explicitly registered task threads)",
                "Mixin transformation callbacks: PARTIAL; IMixinConfigPlugin records shouldApply/preApply/postApply callbacks, not per-injection method success or final live bytecode",
                "JFR: NEEDS_TEST / not started or controlled by UECS; availability depends on the running Java 17 image",
                "Particle instance enumeration: UNSUPPORTED globally; only explicitly registered particle managers can be observed",
                "Static top-level MOD JAR analysis: AVAILABLE on explicit /uecs scan; no classes are loaded or executed",
                "Static field/method signatures and constant-pool refs: PARTIAL (class files under configured bounds)",
                "Method body call graph / transformer order / transformed byte history: UNSUPPORTED by current safe scanner",
                "Entity lifecycle: AVAILABLE via Forge join/leave events; leave is not equated with permanent deletion",
                "BlockEntity lifecycle: PARTIAL via chunk load/unload events and persistent chunk semantics",
                "Princess independent Actor: AVAILABLE through existing SavedData + SovereignActorRuntime adapter",
                "Nameless Aegis chestplate: AVAILABLE as observed by existing NamelessAegisProtection watchdog",
                "Nameless Sovereign Blade: AVAILABLE as action/result telemetry through existing server combat authority",
                "Custom Manager / Registry: PARTIAL through explicit, known-manager adapters and one-shot registry census",
                "Render / HUD: PARTIAL; server-side Princess boss-bar viewer registration and client boss_health overlay POST are recorded separately; GPU pixels/draw calls are not verified",
                "Network replicas: PARTIAL, AliceMOD packet metadata only; arbitrary third-party packet contents are not intercepted",
                "Persistence: PARTIAL; bounded UECS SavedData journal + atomic config session marker/checkpoint; Princess/player/gameplay state remains owned by original managers",
                "Reference/heap retention graph: UNSUPPORTED without heap/JVM tooling; no full heap scan is performed",
                "Quarantine / destructive remove / restore: NOT AUTHORIZED by UECS; original dedicated policy/authority remains responsible",
                "Native DLL/library monitoring: PARTIAL; OS/JVM identity and native search-path entry count are sampled; already-loaded native module enumeration and external OS modifications are not exposed",
                "Session restart detection: PARTIAL; detects a prior unclean server session after a successful startup marker write; cannot observe crashes before Forge server lifecycle events",
                "External Supervisor: UNSUPPORTED inside this MOD; requires a separate authenticated process and is not emulated by an in-JVM thread",
                "Monitoring overhead: bounded graph + event-driven adapters + periodic JMX + explicitly requested background JAR scan"
        );
    }
}
