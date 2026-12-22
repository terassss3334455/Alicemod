package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.BinahEntity;

/** Replaces only Binah's vanilla boss bar with the bespoke gold/obsidian HUD frame. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class BinahBossBarHud {
    private static final int WIDTH = 488;
    private static final int HEIGHT = 54;

    private BinahBossBarHud() {}

    @SubscribeEvent
    public static void renderBinahBossBar(CustomizeGuiOverlayEvent.BossEventProgress event) {
        Component component = event.getBossEvent().getName();
        if (!(component.getContents() instanceof TranslatableContents translatable)
                || !"boss.alicemod.binah.title".equals(translatable.getKey())) return;

        event.setCanceled(true);
        event.setIncrement(HEIGHT + 8);
        GuiGraphics graphics = event.getGuiGraphics();
        Minecraft minecraft = Minecraft.getInstance();
        int x = (event.getWindow().getGuiScaledWidth() - WIDTH) / 2;
        int y = Math.max(4, event.getY() - 7);

        // Obsidian backing, double inset, and the animated molten-gold health channel.
        graphics.fill(x + 40, y + 23, x + WIDTH - 40, y + 36, 0xE8101116);
        graphics.fill(x + 44, y + 26, x + WIDTH - 44, y + 32, 0xFF211A11);
        float progress = Mth.clamp(event.getBossEvent().getProgress(), 0.0F, 1.0F);
        int innerWidth = WIDTH - 92;
        int filled = Math.round(innerWidth * progress);
        if (filled > 0) {
            // Horizontal segmented fill with a bright top edge and a darker lower edge.
            graphics.fill(x + 46, y + 26, x + 46 + filled, y + 31, 0xFFFF7A16);
            graphics.fill(x + 46, y + 26, x + 46 + filled, y + 28, 0xFFFFD978);
            for (int i = 0; i < filled; i += 18) {
                graphics.fill(x + 46 + i, y + 26, Math.min(x + 46 + i + 1, x + 46 + filled), y + 31, 0x55FFF1C0);
            }
        }

        // Groggy rail is independent from health and remains visible in every phase.
        graphics.fill(x + 46, y + 35, x + WIDTH - 46, y + 38, 0xCC21170F);
        BinahEntity binah = findTrackedBinah(minecraft);
        if (binah != null) {
            int groggyWidth = Math.round((WIDTH - 92) * Mth.clamp(binah.getGroggy() / 1000.0F, 0.0F, 1.0F));
            if (groggyWidth > 0) graphics.fill(x + 46, y + 35, x + 46 + groggyWidth, y + 38, 0xFFFFC34B);
        }

        graphics.drawString(minecraft.font, Component.translatable("boss.alicemod.binah.hud_name"),
                x + 50, y + 7, 0xFFFFE4A1, true);
        graphics.drawString(minecraft.font, component,
                x + 50, y + 16, 0xFFE8D6B7, true);
        if (binah != null) {
            String hp = String.format(java.util.Locale.ROOT, "%,.0f / %,.0f", binah.getHealth(), binah.getMaxHealth());
            int hpX = x + WIDTH - 52 - minecraft.font.width(hp);
            graphics.drawString(minecraft.font, hp, hpX, y + 7, 0xFFFFE9C2, true);
        }
    }

    private static BinahEntity findTrackedBinah(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) return null;
        AABB area = minecraft.player.getBoundingBox().inflate(224.0D, 128.0D, 224.0D);
        return minecraft.level.getEntitiesOfClass(BinahEntity.class, area,
                        entity -> entity.isAlive() && entity.distanceToSqr(minecraft.player) < 224.0D * 224.0D)
                .stream().min((a, b) -> Double.compare(a.distanceToSqr(minecraft.player), b.distanceToSqr(minecraft.player)))
                .orElse(null);
    }
}
