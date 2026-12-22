package net.teramods.alicemod.companion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.security.CodeSource;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Exact same-artifact caller guard for the Companion's public in-process entrypoints.
 * This is defense in depth for ordinary MOD API calls, not a JVM sandbox: code with
 * native/JVMTI or unrestricted in-process instrumentation privileges can still bypass
 * Java-level checks and is deliberately not modified or disabled by this class.
 */
public final class CompanionRuntimeGuard {
    private static final Logger LOGGER = LoggerFactory.getLogger("AliceMOD-Companion");
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final String OWN_SOURCE = sourceKey(AliceModCompanionMod.class);
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<ResponsePermit> RESPONSE_PERMIT = new ThreadLocal<>();

    private CompanionRuntimeGuard() { }

    /**
     * Checks the direct caller of the method which calls this helper. The expected name
     * must be an exact Companion class name and its CodeSource must match the loaded
     * Companion anchor; package prefixes and mod IDs do not grant authority.
     */
    public static boolean isDirectCaller(String expectedClassName) {
        Class<?> caller;
        try {
            caller = WALKER.walk(frames -> frames
                    .skip(2) // this helper, then the guarded entrypoint
                    .map(StackWalker.StackFrame::getDeclaringClass)
                    .findFirst().orElse(null));
        } catch (Throwable failure) {
            return reject(expectedClassName, "<unavailable-stack>");
        }
        boolean expectedCaller = caller != null && expectedClassName != null
                && (expectedClassName.equals(caller.getName())
                || caller.getName().startsWith(expectedClassName + "$"));
        if (expectedCaller && !OWN_SOURCE.equals("<unknown>")
                && OWN_SOURCE.equals(sourceKey(caller))) return true;
        return reject(expectedClassName, caller == null ? "<none>" : caller.getName());
    }

    /**
     * Opens a one-call response-delivery permit only for the Companion network's private
     * dispatcher. It is bound to the client thread and request UUID, then consumed by the
     * client monitor; posting a fake packet event cannot forge this ThreadLocal capability.
     */
    public static ResponsePermit openResponsePermit(UUID requestId) {
        if (requestId == null || RESPONSE_PERMIT.get() != null) return null;
        Class<?> caller;
        try {
            caller = WALKER.walk(frames -> frames
                    .skip(1) // this method, then the direct CompanionGuardianNetwork dispatcher
                    .map(StackWalker.StackFrame::getDeclaringClass)
                    .findFirst().orElse(null));
        } catch (Throwable failure) {
            reject("net.teramods.alicemod.companion.network.CompanionGuardianNetwork", "<unavailable-stack>");
            return null;
        }
        if (caller == null
                || !"net.teramods.alicemod.companion.network.CompanionGuardianNetwork".equals(caller.getName())
                || OWN_SOURCE.equals("<unknown>") || !OWN_SOURCE.equals(sourceKey(caller))) {
            reject("net.teramods.alicemod.companion.network.CompanionGuardianNetwork",
                    caller == null ? "<none>" : caller.getName());
            return null;
        }
        ResponsePermit permit = new ResponsePermit(requestId, Thread.currentThread());
        RESPONSE_PERMIT.set(permit);
        return permit;
    }

    public static boolean hasResponsePermit(UUID requestId) {
        ResponsePermit permit = RESPONSE_PERMIT.get();
        return permit != null && !permit.closed && requestId != null
                && requestId.equals(permit.requestId) && Thread.currentThread() == permit.ownerThread;
    }

    public static final class ResponsePermit implements AutoCloseable {
        private final UUID requestId;
        private final Thread ownerThread;
        private boolean closed;

        private ResponsePermit(UUID requestId, Thread ownerThread) {
            this.requestId = requestId;
            this.ownerThread = ownerThread;
        }

        @Override public void close() {
            if (Thread.currentThread() != ownerThread) return;
            closed = true;
            if (RESPONSE_PERMIT.get() == this) RESPONSE_PERMIT.remove();
        }
    }

    private static boolean reject(String expected, String actual) {
        String key = String.valueOf(expected) + "|" + actual;
        if (REPORTED.add(key)) {
            LOGGER.warn("[COMPANION_INGRESS] rejected external caller expected={} actual={}", expected, actual);
        }
        return false;
    }

    private static String sourceKey(Class<?> type) {
        try {
            CodeSource source = type.getProtectionDomain() == null
                    ? null : type.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) return "<unknown>";
            URI uri = source.getLocation().toURI().normalize();
            return uri.toASCIIString();
        } catch (Throwable ignored) {
            return "<unknown>";
        }
    }
}
