package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

import java.util.UUID;

/** Five-second, edge-inward digital disintegration overlay for the player struck by the Princess. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class NamelessPlayerErasureOverlay {
    private static UUID activeAttack;
    private static long startedAtMillis = Long.MIN_VALUE;
    private static long receivedAtMillis = Long.MIN_VALUE;
    private static int durationTicks = 100;
    private static boolean waitingForClientWorld;

    private NamelessPlayerErasureOverlay() { }

    public static void start(UUID attackId, int ticks) {
        if (attackId == null) return;
        if (attackId.equals(activeAttack) && startedAtMillis != Long.MIN_VALUE) return;
        Minecraft mc = Minecraft.getInstance();
        activeAttack = attackId;
        receivedAtMillis = net.minecraft.Util.getMillis();
        durationTicks = Mth.clamp(ticks, 20, 200);
        // Do not discard a valid server cue just because it arrives during a respawn,
        // dimension transition, or the brief interval before LocalPlayer is constructed.
        waitingForClientWorld = mc.level == null || mc.player == null;
        startedAtMillis = waitingForClientWorld ? Long.MIN_VALUE : net.minecraft.Util.getMillis();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void render(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (activeAttack == null) return;
        if (mc.level == null || mc.player == null) {
            waitingForClientWorld = true;
            // Avoid replaying an old cue indefinitely if the client never returns to a world.
            if (receivedAtMillis != Long.MIN_VALUE
                    && net.minecraft.Util.getMillis() - receivedAtMillis > 15_000L) clear();
            return;
        }
        if (waitingForClientWorld || startedAtMillis == Long.MIN_VALUE) {
            waitingForClientWorld = false;
            startedAtMillis = net.minecraft.Util.getMillis();
        }
        double age = Math.max(0L, net.minecraft.Util.getMillis() - startedAtMillis) / 50.0D;
        if (age < 0.0D) return;
        double progress = Mth.clamp(age / (double) durationTicks, 0.0D, 1.0D);
        if (progress >= 1.0D) {
            startedAtMillis = Long.MIN_VALUE;
            receivedAtMillis = Long.MIN_VALUE;
            activeAttack = null;
            waitingForClientWorld = false;
            return;
        }

        GuiGraphics graphics = event.getGuiGraphics();
        int width = event.getWindow().getGuiScaledWidth();
        int height = event.getWindow().getGuiScaledHeight();
        // 0..80%: corrupted pixel tiles consume the view from every outer edge inward.
        // 80..91%: full black. 91..100%: hard white overexposure before the death transition.
        if (progress < 0.80D) {
            double dissolve = easeOut(progress / 0.80D);
            int columns = 42;
            int rows = 24;
            int maxDepth = Math.min(columns, rows) / 2;
            int tileW = (width + columns - 1) / columns;
            int tileH = (height + rows - 1) / rows;
            for (int row = 0; row < rows; row++) {
                int edgeY = Math.min(row, rows - 1 - row);
                for (int col = 0; col < columns; col++) {
                    int edgeX = Math.min(col, columns - 1 - col);
                    int edgeDepth = Math.min(edgeX, edgeY);
                    double jitter = hash01(col, row, activeAttack) * 0.62D - 0.31D;
                    double threshold = dissolve * maxDepth + jitter;
                    if (edgeDepth > threshold) continue;

                    int x0 = col * tileW;
                    int y0 = row * tileH;
                    int x1 = Math.min(width, x0 + tileW + 1);
                    int y1 = Math.min(height, y0 + tileH + 1);
                    double frontier = Mth.clamp(1.0D - Math.abs(edgeDepth - threshold) / 1.6D, 0.0D, 1.0D);
                    graphics.fill(x0, y0, x1, y1, 0xFF000000);
                    if (frontier > 0.15D && hash01(row, col, activeAttack) > 0.52D) {
                        int glitch = (Mth.clamp((int)(frontier * 165.0D), 0, 165) << 24) | 0x008B54FF;
                        graphics.fill(x0, y0, x1, y1, glitch);
                    }
                }
            }
            int vignette = Mth.clamp((int)(progress * 62.0D), 0, 62);
            if (vignette > 0) graphics.fill(0, 0, width, height, (vignette << 24) | 0x00130B22);
            if (progress > 0.55D) {
                // A few horizontal scan tears make the boundary feel like data loss, not smoke.
                int tears = 3 + (int)(progress * 7.0D);
                for (int i = 0; i < tears; i++) {
                    double v = hash01(i, (int)age, activeAttack);
                    int y = (int)(v * height);
                    int h = 1 + (int)(hash01(i + 37, (int)age, activeAttack) * 4.0D);
                    int a = Mth.clamp((int)(progress * 105.0D), 0, 105);
                    graphics.fill(0, y, width, Math.min(height, y + h), (a << 24) | 0x0034E7FF);
                }
            }
        } else if (progress < 0.91D) {
            graphics.fill(0, 0, width, height, 0xFF000000);
        } else {
            double white = Mth.clamp((progress - 0.91D) / 0.08D, 0.0D, 1.0D);
            graphics.fill(0, 0, width, height, (Mth.clamp((int)(white * 255.0D), 0, 255) << 24) | 0x00FFFFFF);
        }
    }

    public static void clear() {
        activeAttack = null;
        startedAtMillis = Long.MIN_VALUE;
        receivedAtMillis = Long.MIN_VALUE;
        waitingForClientWorld = false;
    }

    private static double easeOut(double value) {
        double t = Mth.clamp(value, 0.0D, 1.0D);
        return 1.0D - Math.pow(1.0D - t, 2.25D);
    }

    private static double hash01(int x, int y, UUID seed) {
        long a = seed == null ? 0L : seed.getMostSignificantBits();
        long b = seed == null ? 0L : seed.getLeastSignificantBits();
        long h = a ^ Long.rotateLeft(b, 19) ^ (long)x * 0x9E3779B97F4A7C15L ^ (long)y * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 30; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27; h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * 0x1.0p-53;
    }
}
