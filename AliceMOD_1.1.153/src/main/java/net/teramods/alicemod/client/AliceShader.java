package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;


public final class AliceShader {
    private static boolean active;
    private static boolean failed;
    private AliceShader() {}
    public static void reset() {
        if (active) {
            try { Minecraft.getInstance().gameRenderer.shutdownEffect(); }
            catch (RuntimeException ignored) { /* World teardown can already have released the chain. */ }
        }
        active = false;
        failed = false;
    }
    public static void apply() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) { reset(); return; }
        if (AliceConfig.SHADERS_ENABLED.get()) {
            if (active || failed) return;
            try {
                mc.gameRenderer.loadEffect(new ResourceLocation(AliceMOD.MODID, "shaders/post/aurora.json"));
                active = true;
            } catch (RuntimeException exception) {
                active = false;
                failed = true; // Avoid logging the same shader failure every client tick.
                AliceMOD.LOGGER.error("Could not load AliceMOD aurora shader", exception);
            }
        } else {
            if (active) mc.gameRenderer.shutdownEffect();
            active = false;
            failed = false;
        }
    }
}
