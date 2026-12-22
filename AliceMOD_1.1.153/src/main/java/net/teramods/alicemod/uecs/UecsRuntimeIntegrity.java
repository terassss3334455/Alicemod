package net.teramods.alicemod.uecs;

import net.teramods.alicemod.mixin.UECSMixinAuditPlugin;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Bounded health probes for explicitly registered UECS/AliceMOD tasks. */
public final class UecsRuntimeIntegrity {
    private static final int MAX_TASKS = 128;
    private static final ConcurrentHashMap<String, Pulse> TASKS = new ConcurrentHashMap<>();
    private static volatile List<String> environmentSnapshot;

    private UecsRuntimeIntegrity() { }

    /** Resets server-thread identities when an integrated server is replaced inside the same JVM. */
    public static void resetForNewServerSession() {
        TASKS.replaceAll((id, pulse) -> new Pulse(pulse.stableId, pulse.ownerClass, -1L,
                "not-observed", "UNKNOWN", pulse.active, -1L, 0L));
    }

    /** Registers a required task so a missing first heartbeat can be distinguished from an unregistered task. */
    public static void expectTask(String stableId, String ownerClass) {
        if (stableId == null || stableId.isBlank()) return;
        TASKS.putIfAbsent(stableId, new Pulse(stableId, safe(ownerClass), -1L,
                "not-observed", "UNKNOWN", true, -1L, 0L));
    }

    public static void heartbeat(String stableId, String ownerClass, boolean active, long tick) {
        if (stableId == null || stableId.isBlank()) return;
        Thread current = Thread.currentThread();
        TASKS.put(stableId, new Pulse(stableId, safe(ownerClass), current.getId(),
                safe(current.getName()), current.getState().name(), active, tick, System.currentTimeMillis()));
        if (TASKS.size() > MAX_TASKS) {
            TASKS.entrySet().stream().sorted(Comparator.comparingLong(e -> e.getValue().lastHeartbeatMillis))
                    .limit(Math.max(1, TASKS.size() - MAX_TASKS)).forEach(e -> TASKS.remove(e.getKey(), e.getValue()));
        }
    }

    public static List<String> taskLines(long currentServerTick) {
        ArrayList<String> lines = new ArrayList<>();
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        TASKS.values().stream().sorted(Comparator.comparing(Pulse::stableId)).forEach(p -> {
            long allowedStale = p.stableId.startsWith("jvm:") ? 1200L
                    : p.stableId.contains("static-jar-scan") ? 2400L : 200L;
            long age = p.lastServerTick < 0L ? currentServerTick + 1L
                    : Math.max(0L, currentServerTick - p.lastServerTick);
            String status = !p.active ? "IDLE" : p.threadId < 0L
                    ? (age > allowedStale ? "MISSING_HEARTBEAT" : "AWAITING_FIRST_HEARTBEAT")
                    : age > allowedStale ? "STALE_HEARTBEAT" : "HEARTBEAT_OK";
            String live = "not-queried";
            if (p.active && p.threadId >= 0L) {
                try {
                    ThreadInfo info = threads.getThreadInfo(p.threadId, 0);
                    live = info == null ? "THREAD_NOT_FOUND" : "ALIVE:" + info.getThreadState().name();
                } catch (Throwable unavailable) { live = "THREAD_STATUS_UNAVAILABLE"; }
            }
            lines.add(status + " id=" + p.stableId + " owner=" + p.ownerClass + " ageTicks=" + age
                    + " threadId=" + p.threadId + " thread=" + p.threadName
                    + " lastObservedState=" + p.threadState + " jmx=" + live);
        });
        if (lines.isEmpty()) lines.add("No explicit task heartbeats have been registered yet.");
        return List.copyOf(lines);
    }

    public static int staleTaskCount(long currentServerTick) {
        int count = 0;
        for (Pulse p : TASKS.values()) {
            long threshold = p.stableId.startsWith("jvm:") ? 1200L
                    : p.stableId.contains("static-jar-scan") ? 2400L : 200L;
            if (p.active && (p.threadId < 0L ? currentServerTick + 1L > threshold
                    : currentServerTick - p.lastServerTick > threshold)) count++;
        }
        return count;
    }

    public static List<String> environmentLines() {
        List<String> cached = environmentSnapshot;
        if (cached != null) return cached;
        ArrayList<String> out = new ArrayList<>();
        try {
            var runtime = ManagementFactory.getRuntimeMXBean();
            List<String> args = runtime.getInputArguments();
            long javaAgent = args.stream().filter(a -> a.startsWith("-javaagent:")).count();
            long agentLib = args.stream().filter(a -> a.startsWith("-agentlib:")).count();
            long agentPath = args.stream().filter(a -> a.startsWith("-agentpath:")).count();
            String libraryPath = System.getProperty("java.library.path", "");
            int libraryPathEntries = libraryPath.isBlank() ? 0 : libraryPath.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator)).length;
            String classPath = System.getProperty("java.class.path", "");
            int classPathEntries = classPath.isBlank() ? 0 : classPath.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator)).length;
            ClassLoader app = UecsRuntimeIntegrity.class.getClassLoader();
            ClassLoader context = Thread.currentThread().getContextClassLoader();
            out.add("JAVA version=" + safe(System.getProperty("java.version")) + " vm=" + safe(System.getProperty("java.vm.name")));
            out.add("OS name=" + safe(System.getProperty("os.name")) + " arch=" + safe(System.getProperty("os.arch")));
            out.add("CLASSLOADERS UECS=" + loaderName(app) + " context=" + loaderName(context)
                    + " system=" + loaderName(ClassLoader.getSystemClassLoader()));
            out.add("LAUNCH classPathEntries=" + classPathEntries + " javaLibrarySearchPathEntries=" + libraryPathEntries
                    + " javaagentArgs=" + javaAgent + " agentlibArgs=" + agentLib + " agentpathArgs=" + agentPath);
            out.add("CAPABILITIES ModLauncher=" + classPresent("cpw.mods.modlauncher.Launcher")
                    + " Mixin=" + classPresent("org.spongepowered.asm.mixin.MixinEnvironment")
                    + " InstrumentationAgentArgumentPresent=" + (javaAgent > 0 || agentLib > 0 || agentPath > 0));
            out.add("NATIVE_BOUNDARY Loaded DLL/native-library enumeration is not exposed by ordinary Java APIs; search-path metadata only.");
            out.add("PATH_PRIVACY Absolute classpath/native search paths and raw JVM arguments are intentionally not written to the report.");
        } catch (Throwable failure) {
            out.add("Environment probe partial: " + failure.getClass().getSimpleName());
        }
        environmentSnapshot = List.copyOf(out);
        return environmentSnapshot;
    }

    public static List<String> mixinLines() { return UECSMixinAuditPlugin.snapshotLines(); }

    private static boolean classPresent(String name) {
        try { Class.forName(name, false, Thread.currentThread().getContextClassLoader()); return true; }
        catch (Throwable ignored) { return false; }
    }
    private static String loaderName(ClassLoader loader) { return loader == null ? "<bootstrap>" : loader.getClass().getName(); }
    private static String safe(String value) { return value == null ? "unknown" : value.replace('\n', ' ').replace('\r', ' '); }

    private record Pulse(String stableId, String ownerClass, long threadId, String threadName,
                         String threadState, boolean active, long lastServerTick, long lastHeartbeatMillis) { }
}
