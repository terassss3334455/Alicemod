package net.teramods.alicemod.client;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

import java.util.UUID;

/** A presentation overlay for the Actor-owned defeat sequence; it does not touch world state. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class NamelessPrincessDefeatCinematic {
    private static UUID actorId;
    private static long startedAt = Long.MIN_VALUE;
    private static int durationTicks = 180;

    private NamelessPrincessDefeatCinematic() { }

    public static void start(UUID id, int ticks) {
        if (id == null) return;
        if (id.equals(actorId) && startedAt != Long.MIN_VALUE) return;
        actorId = id;
        durationTicks = Mth.clamp(ticks, 40, 600);
        startedAt = Util.getMillis();
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        if (actorId == null || startedAt == Long.MIN_VALUE) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) return;

        double ageTicks = Math.max(0L, Util.getMillis() - startedAt) / 50.0D;
        float progress = Mth.clamp((float) (ageTicks / durationTicks), 0.0F, 1.0F);
        if (progress >= 1.0F) {
            actorId = null;
            startedAt = Long.MIN_VALUE;
            return;
        }

        int width = event.getWindow().getGuiScaledWidth();
        int height = event.getWindow().getGuiScaledHeight();
        GuiGraphics graphics = event.getGuiGraphics();
        float fadeIn = Mth.clamp((float) (ageTicks / 18.0D), 0.0F, 1.0F);
        float fadeOut = Mth.clamp((float) ((durationTicks - ageTicks) / 35.0D), 0.0F, 1.0F);
        int alpha = Mth.clamp((int) (Math.min(fadeIn, fadeOut) * 105.0F), 0, 105);
        graphics.fill(0, 0, width, height, (alpha << 24) | 0x00100824);

        float pulse = 0.5F + 0.5F * Mth.sin((float) (ageTicks * 0.105D));
        int color = 0xFF000000 | (int) (150 + 80 * pulse) << 16 | (int) (105 + 75 * pulse) << 8 | 0xFF;
        if (ageTicks > 22.0D) {
            graphics.drawCenteredString(minecraft.font,
                    net.minecraft.network.chat.Component.translatable("cinematic.alicemod.nameless_princess_defeated"),
                    width / 2, height / 2 - 7, color);
        }
        if (progress > 0.68F) {
            int bandAlpha = Mth.clamp((int) ((progress - 0.68F) / 0.32F * 90.0F), 0, 90);
            graphics.fill(0, 0, width, 2 + (int) (height * progress), (bandAlpha << 24) | 0x00B7A5FF);
        }
    }
}
