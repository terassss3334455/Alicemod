package net.teramods.alicemod.prelaunchbootstrap;

/**
 * Safety stub retained for source compatibility with older AliceMOD entry points.
 * The external ModLauncher PreLaunch service installer is intentionally disabled.
 * It must not copy a service JAR into mods, request a relaunch, or start another JVM.
 */
public final class AlicePrelaunchBootstrapInstaller {
    private AlicePrelaunchBootstrapInstaller() { }

    public static void installForActiveInstance() {
        System.out.println("[AliceMOD PreLaunch Bootstrap] DISABLED: no service installation or restart will be attempted.");
    }
}
