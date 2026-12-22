package net.teramods.alicemod.diagnostics;

import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;
import org.lwjgl.opengl.GL11;

import java.util.Locale;

/** Low-cost client frame-time observer. It samples one render-stage timestamp per frame. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientPerformanceDiagnostics {
    private static final int WINDOW_FRAMES = 180;
    private static final int REPORT_COOLDOWN_WINDOWS = 4;

    private static long previousFrameNanos;
    private static long frameTotalNanos;
    private static long frameMaxNanos;
    private static int frames;
    private static int slowFrames;
    private static int stutterFrames;
    private static int windowsSinceReport;

    private ClientPerformanceDiagnostics() { }

    @SubscribeEvent
    public static void onWorldRenderStage(RenderLevelStageEvent event) {
        try { sampleFrame(event); }
        catch (Throwable diagnosticFailure) {
            // A diagnostic failure must never break rendering or the client tick.
            previousFrameNanos = 0L;
        }
    }

    private static void sampleFrame(RenderLevelStageEvent event) {
        if (event == null || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        if (!isEnabled()) {
            previousFrameNanos = 0L;
            frameTotalNanos = 0L;
            frameMaxNanos = 0L;
            frames = 0;
            slowFrames = 0;
            stutterFrames = 0;
            windowsSinceReport = 0;
            return;
        }

        long now = System.nanoTime();
        long delta = previousFrameNanos == 0L ? 0L : Math.max(0L, now - previousFrameNanos);
        previousFrameNanos = now;
        if (delta == 0L) return;

        frameTotalNanos += delta;
        frameMaxNanos = Math.max(frameMaxNanos, delta);
        frames++;
        double frameMs = delta / 1_000_000.0D;
        if (frameMs >= 33.3D) slowFrames++;
        if (frameMs >= 50.0D) stutterFrames++;
        if (frames < WINDOW_FRAMES) return;

        double averageMs = (frameTotalNanos / (double) frames) / 1_000_000.0D;
        double maximumMs = frameMaxNanos / 1_000_000.0D;
        boolean lagWindow = averageMs >= 33.3D || maximumMs >= 150.0D
                || slowFrames >= Math.max(12, WINDOW_FRAMES / 10);

        Minecraft minecraft = Minecraft.getInstance();
        String renderer = rendererName();
        int renderDistance = minecraft.options == null ? -1 : minecraft.options.renderDistance().get();
        double fps = averageMs <= 0.0D ? 0.0D : 1000.0D / averageMs;

        if (lagWindow) {
            if (windowsSinceReport >= REPORT_COOLDOWN_WINDOWS) {
                AliceMOD.LOGGER.warn(
                        "[AliceMOD-PerfDiag][CLIENT] slow frame window: frames={} avgFrameMs={} maxFrameMs={} " +
                                "framesOver33ms={} framesOver50ms={} fpsEstimate={} renderDistance={} renderer={}",
                        frames, oneDecimal(averageMs), oneDecimal(maximumMs), slowFrames, stutterFrames,
                        oneDecimal(fps), renderDistance, renderer);
                windowsSinceReport = 0;
            } else {
                windowsSinceReport++;
            }
        } else {
            windowsSinceReport++;
            if (windowsSinceReport >= 20) {
                AliceMOD.LOGGER.info(
                        "[AliceMOD-PerfDiag][CLIENT] healthy frame baseline: avgFrameMs={} maxFrameMs={} " +
                                "fpsEstimate={} renderDistance={} renderer={}",
                        oneDecimal(averageMs), oneDecimal(maximumMs), oneDecimal(fps), renderDistance, renderer);
                windowsSinceReport = 0;
            }
        }

        frameTotalNanos = 0L;
        frameMaxNanos = 0L;
        frames = 0;
        slowFrames = 0;
        stutterFrames = 0;
    }

    private static boolean isEnabled() {
        try { return AliceConfig.PERFORMANCE_DIAGNOSTICS_ENABLED.get(); }
        catch (Throwable configNotReady) { return true; }
    }

    private static String rendererName() {
        try {
            String value = GL11.glGetString(GL11.GL_RENDERER);
            return value == null || value.isBlank() ? "unknown" : value.replace('\n', ' ').trim();
        } catch (Throwable unavailableContext) {
            return "unavailable";
        }
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
