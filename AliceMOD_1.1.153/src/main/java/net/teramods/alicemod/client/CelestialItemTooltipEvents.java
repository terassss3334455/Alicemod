package net.teramods.alicemod.client;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.teramods.alicemod.AliceMOD;

import java.awt.Color;
import java.util.List;

/** Vanilla Minecraft typography with a smoothly animated spectrum for AliceMOD item tooltips. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class CelestialItemTooltipEvents {
    private CelestialItemTooltipEvents() { }

    @SubscribeEvent
    public static void styleTooltip(ItemTooltipEvent event) {
        if (event == null || event.getItemStack().isEmpty()) return;
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(event.getItemStack().getItem());
        if (key == null || !AliceMOD.MODID.equals(key.getNamespace())) return;

        // ItemTooltipEvent is refreshed as the tooltip is rendered. A single phase per
        // event gives a stable moving gradient without changing Minecraft's font metrics.
        float phase = animationPhase();
        List<Component> lines = event.getToolTip();
        for (int i = 0; i < lines.size(); i++) {
            String plain = lines.get(i).getString();
            lines.set(i, animatedText(plain, i, i == 0, i == 0, phase));
        }

        lines.add(animatedText("✧ ━━━━━ ◆ ━━━━━ ✧", lines.size(), false, false, phase));
        String signature = Component.translatable("tooltip.alicemod.archive_signature").getString();
        lines.add(animatedText(signature, lines.size(), false, true, phase));

        switch (key.getPath()) {
            case "digital_severance_blade" -> addLore(lines, "digital_severance_blade", 4, phase);
            case "nameless_sovereign_blade" -> addLore(lines, "nameless_sovereign_blade", 3, phase);
            case "nameless_aegis_chestplate" -> addLore(lines, "nameless_aegis_chestplate", 3, phase);
            case "hikari" -> addLore(lines, "hikari", 2, phase);
            case "tech_note", "tactical_bd", "alice_spawn_egg", "alice_boss_spawn_egg",
                    "binah_spawn_egg", "alice_grave", "nameless_matter", "binah_core", "binah_summon_relic" ->
                    addLore(lines, key.getPath(), 1, phase);
            case "alice_tablet" -> addLore(lines, "alice_tablet", 2, phase);
            case "blue_archive_diamond", "alice_eleph", "report", "recovery_ticket",
                    "treasure_cache", "skill_disc", "arona_coin", "ancient_artifact",
                    "alice_avatar_key" -> addLore(lines, key.getPath(), 1, phase);
            default -> { }
        }
    }

    private static void addLore(List<Component> lines, String id, int count, float phase) {
        for (int i = 1; i <= count; i++) {
            String text = Component.translatable("tooltip.alicemod." + id + "." + i).getString();
            lines.add(animatedText(text, lines.size(), false, false, phase));
        }
    }

    /**
     * Builds a per-glyph spectrum using Style.EMPTY, which deliberately selects
     * Minecraft's original default font. No custom bitmap font, atlas, size or ascent
     * override is applied. Splitting by Unicode code point keeps supplementary glyphs
     * intact while allowing the gradient to travel smoothly across the line.
     */
    private static Component animatedText(String text, int lineIndex,
                                          boolean bold, boolean italic, float phase) {
        if (text == null || text.isEmpty()) return Component.empty();

        var result = Component.empty();
        int glyphIndex = 0;
        for (int offset = 0; offset < text.length();) {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);

            float hue = phase + lineIndex * 0.047f + glyphIndex * 0.018f;
            int color = spectrumColor(hue, bold ? 0.62f : 0.48f, 1.0f);
            Style style = Style.EMPTY.withColor(color).withBold(bold).withItalic(italic);
            result.append(Component.literal(new String(Character.toChars(codePoint))).withStyle(style));
            glyphIndex++;
        }
        return result;
    }

    /** About one complete hue cycle every 12.5 seconds. */
    private static float animationPhase() {
        double seconds = System.nanoTime() / 1_000_000_000.0D;
        return (float) ((seconds * 0.08D) % 1.0D);
    }

    private static int spectrumColor(float hue, float saturation, float brightness) {
        float wrappedHue = hue - (float) Math.floor(hue);
        return 0xFF000000 | (Color.HSBtoRGB(wrappedHue, saturation, brightness) & 0x00FFFFFF);
    }

    @SubscribeEvent
    public static void tintTooltipFrame(RenderTooltipEvent.Color event) {
        if (event == null || event.getItemStack().isEmpty()) return;
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(event.getItemStack().getItem());
        if (key == null || !AliceMOD.MODID.equals(key.getNamespace())) return;

        // Keep the nebula glass background, while its border follows the same slow spectrum.
        float phase = animationPhase();
        event.setBackgroundStart(0xF0091027);
        event.setBackgroundEnd(0xF01D103B);
        event.setBorderStart(spectrumColor(phase, 0.62f, 1.0f));
        event.setBorderEnd(spectrumColor(phase + 0.42f, 0.55f, 1.0f));
    }
}
