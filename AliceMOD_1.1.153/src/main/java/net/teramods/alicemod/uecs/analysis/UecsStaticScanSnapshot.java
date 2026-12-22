package net.teramods.alicemod.uecs.analysis;

import java.util.List;

/** Bounded inventory-only scan result. It never loads or executes scanned classes. */
public record UecsStaticScanSnapshot(long completedAtMillis, int scannedJars, int unreadableJars,
                                     long classEntries, long fieldDeclarations, long methodDeclarations,
                                     long constantPoolMethodReferences, long constantPoolFieldReferences,
                                     int modsTomlEntries, int jarsWithMixinMetadata,
                                     int jarsWithServiceDescriptors, int nestedJarEntries, List<String> modIds,
                                     List<String> sampleClasses, List<String> warnings) {
    public UecsStaticScanSnapshot {
        modIds = modIds == null ? List.of() : List.copyOf(modIds);
        sampleClasses = sampleClasses == null ? List.of() : List.copyOf(sampleClasses);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public String summary() {
        return "JARs=" + scannedJars + ", unreadable=" + unreadableJars
                + ", classes=" + classEntries + ", fields=" + fieldDeclarations
                + ", methods=" + methodDeclarations + ", cpMethodRefs=" + constantPoolMethodReferences
                + ", cpFieldRefs=" + constantPoolFieldReferences + ", mods.toml=" + modsTomlEntries
                + ", mixinJars=" + jarsWithMixinMetadata + ", serviceJars=" + jarsWithServiceDescriptors
                + ", nestedJars=" + nestedJarEntries + ", modIds=" + modIds.size()
                + ", warnings=" + warnings.size();
    }
}
