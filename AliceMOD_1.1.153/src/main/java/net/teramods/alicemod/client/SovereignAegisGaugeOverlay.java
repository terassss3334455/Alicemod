package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

/** Client presentation only; the server remains the sole owner of gauge values. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class SovereignAegisGaugeOverlay {
    private static volatile int gauge = 1_000;
    private static volatile boolean visible;

    private SovereignAegisGaugeOverlay() { }

    public static void update(int nextGauge, boolean nextVisible) {
        gauge = Mth.clamp(nextGauge, 0, 1_000);
        visible = nextVisible;
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!visible || minecraft.player == null || minecraft.level == null) return;

        GuiGraphics graphics = event.getGuiGraphics();
        int width = event.getWindow().getGuiScaledWidth();
        int centerX = width / 2;
        int barWidth = 150;
        int x = centerX - barWidth / 2;
        int y = event.getWindow().getGuiScaledHeight() - 44;
        int fill = (int) (barWidth * (gauge / 1_000.0F));

        graphics.fill(x - 2, y - 2, x + barWidth + 2, y + 13, 0xC0101020);
        graphics.fill(x, y, x + barWidth, y + 8, 0xFF29243B);
        if (fill > 0) graphics.fill(x, y, x + fill, y + 8, gauge > 250 ? 0xFFB58CFF : 0xFFE45E9A);
        graphics.drawCenteredString(minecraft.font,
                net.minecraft.network.chat.Component.translatable("hud.alicemod.sovereign_aegis_gauge", gauge, 1_000),
                centerX, y - 11, 0xFFEADFFF);
    }
}
