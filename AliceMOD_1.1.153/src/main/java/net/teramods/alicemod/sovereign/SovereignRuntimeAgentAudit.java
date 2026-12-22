package net.teramods.alicemod.sovereign;

import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Read-only runtime Agent and foreign entity-system observability for AliceMOD.
 *
 * The audit inspects root and embedded JAR manifests, plus bounded class-name/constant-pool
 * hints. It never loads third-party classes, invokes their entry points, detaches Agents,
 * rewrites JARs, or changes foreign manager collections. A declaration or bytecode hint is
 * evidence of a capability in a file, not proof that the corresponding code is active.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignRuntimeAgentAudit {
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();
    private static final Pattern AGENT_TOKEN = Pattern.compile(
            "(?i)(-javaagent:[^\\s]+|-agentlib:[^\\s]+|-agentpath:[^\\s]+|-Xrun[^\\s]+)");
    private static final String[] MANIFEST_AGENT_KEYS = {
            "Premain-Class", "Agent-Class", "Launcher-Agent-Class"
    };
    private static final int MAX_NESTED_JAR_BYTES = 16 * 1024 * 1024;
    private static final int MAX_CLASS_BYTES = 2 * 1024 * 1024;
    private static final int MAX_NESTED_JARS_PER_MOD = 32;
    private static final int MAX_STRUCTURE_HINTS = 28;
    private static final int MAX_CAPABILITY_CLASSES = 8;

    private SovereignRuntimeAgentAudit() { }

    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        if (!AliceConfig.RUNTIME_AGENT_AUDIT_ENABLED.get()) return;
        auditRuntimeArguments();
        auditEnvironmentAgentHints();
        auditModJarContents();
        AliceMOD.LOGGER.info("[SOVEREIGN_RUNTIME_AUDIT] dynamicAttachInspection=UNAVAILABLE "
                + "policy=READ_ONLY thirdPartyAgentsWereNotDisabled=true");
    }

    private static void auditRuntimeArguments() {
        try {
            List<String> arguments = ManagementFactory.getRuntimeMXBean().getInputArguments();
            for (String argument : arguments) {
                String token = agentToken(argument);
                if (!token.isBlank()) report("JVM_ARGUMENT", token);
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.warn("[SOVEREIGN_RUNTIME_AUDIT] JVM argument inspection failed: {}",
                    failure.toString());
        }
    }

    private static void auditEnvironmentAgentHints() {
        for (String key : List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
            try {
                String value = System.getenv(key);
                if (value == null || value.isBlank()) continue;
                Matcher matcher = AGENT_TOKEN.matcher(value);
                while (matcher.find()) report("ENVIRONMENT_HINT:" + key, agentToken(matcher.group()));
            } catch (Throwable failure) {
                AliceMOD.LOGGER.debug("[SOVEREIGN_RUNTIME_AUDIT] Environment inspection for {} failed: {}",
                        key, failure.toString());
            }
        }
    }

    private static String agentToken(String argument) {
        if (argument == null) return "";
        String value = argument.trim();
        String lower = value.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("-javaagent:") || lower.startsWith("-agentlib:")
                || lower.startsWith("-agentpath:") || lower.startsWith("-xrun"))) return "";

        int colon = value.indexOf(':');
        if (colon >= 0 && colon + 1 < value.length()) value = value.substring(colon + 1);
        int optionSeparator = value.indexOf('=');
        if (optionSeparator >= 0) value = value.substring(0, optionSeparator);
        if (value.startsWith("//")) value = value.substring(2);
        try {
            Path path = Path.of(value);
            Path name = path.getFileName();
            if (name != null) value = name.toString();
        } catch (Throwable ignored) {
            // Agent library names are not always filesystem paths.
        }
        return value.length() > 180 ? value.substring(value.length() - 180) : value;
    }

    private static void auditModJarContents() {
        Path modsDirectory;
        try {
            modsDirectory = FMLPaths.MODSDIR.get();
        } catch (Throwable failure) {
            AliceMOD.LOGGER.warn("[SOVEREIGN_RUNTIME_AUDIT] mods directory is unavailable: {}",
                    failure.toString());
            return;
        }
        if (modsDirectory == null || !Files.isDirectory(modsDirectory)) {
            AliceMOD.LOGGER.info("[SOVEREIGN_RUNTIME_AUDIT] modsDirectoryStatus=NOT_FOUND");
            return;
        }

        try (Stream<Path> files = Files.list(modsDirectory)) {
            files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted()
                    .forEach(SovereignRuntimeAgentAudit::inspectModJar);
        } catch (IOException failure) {
            AliceMOD.LOGGER.warn("[SOVEREIGN_RUNTIME_AUDIT] mods JAR scan failed: {}",
                    failure.toString());
        }
    }

    private static void inspectModJar(Path jarPath) {
        String outerName = jarPath.getFileName().toString();
        try (JarFile jar = new JarFile(jarPath.toFile(), false)) {
            Manifest rootManifest = jar.getManifest();
            if (hasAgentDeclaration(rootManifest)) {
                inspectManifest(outerName, sha256(jarPath), rootManifest, "ROOT_JAR");
            }

            Set<String> structureHints = new LinkedHashSet<>();
            Set<String> removalApiHints = new LinkedHashSet<>();
            Set<String> capabilityClasses = new LinkedHashSet<>();
            CapabilityHints capabilities = new CapabilityHints();
            int nestedCount = 0;

            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String entryName = entry.getName();
                String lower = entryName.toLowerCase(Locale.ROOT);

                if (lower.endsWith(".class")) collectStructureHint(entryName, lower, structureHints);
                if (lower.endsWith(".class") && isRemovalApiCandidate(lower)) {
                    try (InputStream input = jar.getInputStream(entry)) {
                        byte[] bytes = readBounded(input, MAX_CLASS_BYTES);
                        if (bytes != null) collectRemovalApiHint(entryName, bytes, removalApiHints);
                    } catch (Throwable failure) {
                        AliceMOD.LOGGER.debug("[SOVEREIGN_RUNTIME_AUDIT] removal API hint scan failed for {}!{}: {}",
                                outerName, entryName, failure.toString());
                    }
                }

                // Only inspect classes in an explicit agent/coremod area. This avoids
                // walking and reading every class in every installed mod on server start.
                if (lower.endsWith(".class") && isInstrumentationCandidate(lower)) {
                    try (InputStream input = jar.getInputStream(entry)) {
                        byte[] bytes = readBounded(input, MAX_CLASS_BYTES);
                        if (bytes != null && capabilities.observe(bytes)) {
                            if (capabilityClasses.size() < MAX_CAPABILITY_CLASSES) {
                                capabilityClasses.add(entryName);
                            }
                        }
                    } catch (Throwable failure) {
                        AliceMOD.LOGGER.debug("[SOVEREIGN_RUNTIME_AUDIT] class hint scan failed for {}!{}: {}",
                                outerName, entryName, failure.toString());
                    }
                }

                if (lower.endsWith(".jar") && nestedCount++ < MAX_NESTED_JARS_PER_MOD) {
                    inspectEmbeddedJar(outerName, jar, entry);
                }
            }

            if (!removalApiHints.isEmpty()) {
                reportOnce("REMOVAL_API_HINTS|" + outerName + "|" + String.join(";", removalApiHints),
                        "[SOVEREIGN_RUNTIME_AUDIT] status=FOREIGN_REMOVAL_API_CANDIDATE "
                                + "jar=" + outerName + " apiHints=" + String.join(";", removalApiHints)
                                + " ; static classfile tokens only; adapter support still requires a documented public contract");
            }
            if (!structureHints.isEmpty()) {
                reportOnce("STRUCTURE_HINTS|" + outerName + "|" + String.join(";", structureHints),
                        "[SOVEREIGN_RUNTIME_AUDIT] status=FOREIGN_ENTITY_SYSTEM_STRUCTURE_HINT "
                                + "jar=" + outerName + " classNameHints=" + String.join(";", structureHints)
                                + " ; hints are names only, not proof of active protection");
            }
            if (capabilities.any()) {
                reportOnce("INSTRUMENTATION_HINTS|" + outerName + "|" + capabilities.key(),
                        "[SOVEREIGN_RUNTIME_AUDIT] status=INSTRUMENTATION_BYTECODE_HINT "
                                + "jar=" + outerName + " signals=" + capabilities.key()
                                + " classes=" + String.join(";", capabilityClasses)
                                + " ; static capability hint only, runtime execution is not confirmed");
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_RUNTIME_AUDIT] Could not inspect {}: {}",
                    outerName, failure.toString());
        }
    }

    private static void inspectManifest(String outerName, String digest, Manifest manifest, String location) {
        if (manifest == null) return;
        Attributes attributes = manifest.getMainAttributes();
        for (String key : MANIFEST_AGENT_KEYS) {
            String value = attributes.getValue(key);
            if (value == null || value.isBlank()) continue;
            String declaration = key + "=" + value.trim();
            String reportKey = location + "|" + outerName + "|" + digest + "|" + declaration;
            reportOnce(reportKey,
                    "[SOVEREIGN_RUNTIME_AUDIT] status=AGENT_MANIFEST_DECLARED_NOT_CONFIRMED "
                            + "jar=" + outerName + " sha256=" + digest + " location=" + location
                            + " attribute=" + declaration
                            + " ; this does not prove the Agent is active");
        }
    }

    private static void inspectEmbeddedJar(String outerName, JarFile outerJar, JarEntry nestedEntry) {
        String nestedName = nestedEntry.getName();
        byte[] nestedBytes;
        try (InputStream input = outerJar.getInputStream(nestedEntry)) {
            nestedBytes = readBounded(input, MAX_NESTED_JAR_BYTES);
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_RUNTIME_AUDIT] Could not read embedded JAR {}!{}: {}",
                    outerName, nestedName, failure.toString());
            return;
        }
        if (nestedBytes == null) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_RUNTIME_AUDIT] Embedded JAR skipped by size limit: {}!{}",
                    outerName, nestedName);
            return;
        }

        String nestedDigest = sha256(nestedBytes);
        try (JarInputStream nestedJar = new JarInputStream(new ByteArrayInputStream(nestedBytes))) {
            Manifest manifest = nestedJar.getManifest();
            boolean declared = hasAgentDeclaration(manifest);
            if (declared) {
                Attributes attrs = manifest.getMainAttributes();
                String premain = safeAttribute(attrs, "Premain-Class");
                String agentmain = safeAttribute(attrs, "Agent-Class");
                String launcher = safeAttribute(attrs, "Launcher-Agent-Class");
                String redefine = safeAttribute(attrs, "Can-Redefine-Classes");
                String retransform = safeAttribute(attrs, "Can-Retransform-Classes");
                reportOnce("EMBEDDED_AGENT|" + outerName + "|" + nestedName + "|" + nestedDigest,
                        "[SOVEREIGN_RUNTIME_AUDIT] status=EMBEDDED_AGENT_DECLARED_NOT_CONFIRMED "
                                + "outerJar=" + outerName + " embeddedJar=" + nestedName
                                + " embeddedSha256=" + nestedDigest
                                + " premainClass=" + premain + " agentClass=" + agentmain
                                + " launcherAgentClass=" + launcher
                                + " canRedefine=" + redefine + " canRetransform=" + retransform
                                + " ; embedded manifest declaration does not prove attach succeeded");
            }

            CapabilityHints nestedCapabilities = new CapabilityHints();
            Set<String> nestedEntryPoints = new LinkedHashSet<>();
            JarEntry classEntry;
            while ((classEntry = nestedJar.getNextJarEntry()) != null) {
                if (classEntry.isDirectory() || !classEntry.getName().endsWith(".class")) continue;
                byte[] classBytes = readBounded(nestedJar, MAX_CLASS_BYTES);
                if (classBytes == null) continue;
                String classPath = classEntry.getName();
                if (containsAscii(classBytes, "agentmain")) nestedEntryPoints.add("agentmain:" + classPath);
                if (containsAscii(classBytes, "premain")) nestedEntryPoints.add("premain:" + classPath);
                nestedCapabilities.observe(classBytes);
            }
            if (declared || nestedCapabilities.any() || !nestedEntryPoints.isEmpty()) {
                reportOnce("EMBEDDED_AGENT_HINTS|" + outerName + "|" + nestedName + "|" + nestedDigest,
                        "[SOVEREIGN_RUNTIME_AUDIT] status=EMBEDDED_AGENT_BYTECODE_HINT "
                                + "outerJar=" + outerName + " embeddedJar=" + nestedName
                                + " entryPoints=" + (nestedEntryPoints.isEmpty() ? "none" : String.join(";", nestedEntryPoints))
                                + " signals=" + nestedCapabilities.key()
                                + " ; static hints only, not proof of runtime activity");
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_RUNTIME_AUDIT] Could not inspect embedded JAR {}!{}: {}",
                    outerName, nestedName, failure.toString());
        }
    }

    private static boolean hasAgentDeclaration(Manifest manifest) {
        if (manifest == null) return false;
        Attributes attributes = manifest.getMainAttributes();
        for (String key : MANIFEST_AGENT_KEYS) {
            String value = attributes.getValue(key);
            if (value != null && !value.isBlank()) return true;
        }
        return false;
    }

    private static String safeAttribute(Attributes attributes, String key) {
        String value = attributes.getValue(key);
        return value == null || value.isBlank() ? "none" : value.trim();
    }

    private static boolean isInstrumentationCandidate(String path) {
        return path.contains("/coremod/") || path.contains("/agent/")
                || path.endsWith("agent.class") || path.endsWith("coremodmain.class");
    }


    private static boolean isRemovalApiCandidate(String lowerClassPath) {
        return lowerClassPath.contains("purger") || lowerClassPath.contains("eraser")
                || lowerClassPath.contains("removalutil") || lowerClassPath.contains("entityremoval");
    }

    private static void collectRemovalApiHint(String entryName, byte[] bytes, Set<String> output) {
        if (output.size() >= 20) return;
        boolean removalMethodToken = containsAscii(bytes, "purge") || containsAscii(bytes, "quickKill")
                || containsAscii(bytes, "deleteEntity") || containsAscii(bytes, "removeEntity");
        boolean callerGateToken = containsAscii(bytes, "CallerGate") || containsAscii(bytes, "ownInvoker")
                || containsAscii(bytes, "AccessChecker") || containsAscii(bytes, "mayPurge")
                || containsAscii(bytes, "mayRemove");
        if (removalMethodToken || callerGateToken) {
            output.add(entryName + "[removalToken=" + removalMethodToken
                    + ",callerGateToken=" + callerGateToken + "]");
        }
    }

    private static void collectStructureHint(String entryName, String lower, Set<String> output) {
        if (output.size() >= MAX_STRUCTURE_HINTS) return;
        String[] markers = {
                "guard", "registry", "ledger", "watchdog", "purger", "mixin",
                "entitylookup", "entityticklist", "persistententitysectionmanager",
                "protectedmap", "protectedset", "protectedlist", "accesschecker",
                "callergate", "caller", "anchorsvault", "entityremoval", "soulcallback"
        };
        for (String marker : markers) {
            if (lower.contains(marker)) {
                output.add(entryName);
                return;
            }
        }
    }

    private static byte[] readBounded(InputStream input, int maximumBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(maximumBytes, 8192));
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) >= 0) {
            if (read == 0) continue;
            total += read;
            if (total > maximumBytes) return null;
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private static boolean containsAscii(byte[] bytes, String token) {
        byte[] needle = token.getBytes(StandardCharsets.UTF_8);
        if (needle.length == 0 || bytes.length < needle.length) return false;
        outer:
        for (int i = 0; i <= bytes.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (bytes[i + j] != needle[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    private static final class CapabilityHints {
        private boolean attachApi;
        private boolean hotSpotSelfAttachSwitch;
        private boolean instrumentationApi;
        private boolean attachCall;
        private boolean transformer;
        private boolean retransform;
        private boolean redefine;

        boolean observe(byte[] bytes) {
            attachApi |= containsAscii(bytes, "com/sun/tools/attach/VirtualMachine")
                    || containsAscii(bytes, "com.sun.tools.attach.VirtualMachine");
            hotSpotSelfAttachSwitch |= containsAscii(bytes, "sun/tools/attach/HotSpotVirtualMachine")
                    || containsAscii(bytes, "sun.tools.attach.HotSpotVirtualMachine")
                    || containsAscii(bytes, "ALLOW_ATTACH_SELF");
            instrumentationApi |= containsAscii(bytes, "java/lang/instrument/Instrumentation");
            attachCall |= containsAscii(bytes, "loadAgent") || containsAscii(bytes, "agentmain");
            transformer |= containsAscii(bytes, "addTransformer") || containsAscii(bytes, "ClassFileTransformer");
            retransform |= containsAscii(bytes, "retransformClasses");
            redefine |= containsAscii(bytes, "redefineClasses") || containsAscii(bytes, "Can-Redefine-Classes");
            return any();
        }

        boolean any() {
            return attachApi || hotSpotSelfAttachSwitch || instrumentationApi || attachCall
                    || transformer || retransform || redefine;
        }

        String key() {
            return "attachApi=" + attachApi
                    + ",selfAttachSwitch=" + hotSpotSelfAttachSwitch
                    + ",instrumentationApi=" + instrumentationApi
                    + ",agentEntryCall=" + attachCall
                    + ",transformer=" + transformer
                    + ",retransform=" + retransform
                    + ",redefine=" + redefine;
        }
    }

    private static void report(String source, String token) {
        if (token == null || token.isBlank()) return;
        String digest = sha256(token.getBytes(StandardCharsets.UTF_8));
        reportOnce(source + "|" + token + "|" + digest,
                "[SOVEREIGN_RUNTIME_AUDIT] status=AGENT_ARGUMENT_PRESENT source=" + source
                        + " token=" + token + " tokenSha256=" + digest
                        + " ; agent activity is not confirmed");
    }

    private static void reportOnce(String key, String message) {
        if (REPORTED.add(key)) AliceMOD.LOGGER.warn("{}", message);
    }

    private static String sha256(Path file) {
        try (InputStream input = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException failure) {
            return "unavailable";
        }
    }

    private static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException impossible) {
            return "unavailable";
        }
    }
}
