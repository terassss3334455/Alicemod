package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceEntity;

@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class AliceWorldOverlay {
    private AliceWorldOverlay() {}
    @SubscribeEvent public static void renderHeadInfo(RenderLivingEvent.Post<?, ?> event) {
        if (!(event.getEntity() instanceof AliceEntity alice)) return;
        Minecraft mc = Minecraft.getInstance();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();
        Font font = mc.font;
        pose.pushPose();
        pose.translate(0.0, alice.getBbHeight() + 0.34, 0.0);
        pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        pose.scale(-0.024f, -0.024f, 0.024f);
        float healthRatio = Math.max(0.0f, Math.min(1.0f, alice.getHealth() / Math.max(1.0f, alice.getMaxHealth())));
        int filled = Math.round(healthRatio * 12.0f);
        String filledBar = "■".repeat(filled);
        String emptyBar = "■".repeat(12 - filled);
        float barLeft = -font.width("■".repeat(12)) / 2.0f;
        if (!filledBar.isEmpty()) font.drawInBatch(filledBar, barLeft, -8, 0xFF65F28B, true, pose.last().pose(), buffers,
                Font.DisplayMode.NORMAL, 0xAA071321, event.getPackedLight());
        if (!emptyBar.isEmpty()) font.drawInBatch(emptyBar, barLeft + font.width(filledBar), -8, 0xFF365044, true, pose.last().pose(), buffers,
                Font.DisplayMode.NORMAL, 0xAA071321, event.getPackedLight());
        String hp = "❤ " + Math.max(0, Math.round(alice.getHealth())) + " / " + Math.round(alice.getMaxHealth());
        font.drawInBatch(hp, -font.width(hp) / 2.0f, 1, 0xFF65F28B, true, pose.last().pose(), buffers,
                Font.DisplayMode.NORMAL, 0x44000000, event.getPackedLight());
        String skill = alice.getSkillLabel();
        if (!skill.isEmpty()) {
            font.drawInBatch(skill, -font.width(skill) / 2.0f, -20, 0xFFB9EFFF, true, pose.last().pose(), buffers,
                    Font.DisplayMode.NORMAL, 0x8808172A, event.getPackedLight());
        } else if (alice.getCharge() > 0) {
            String charge = "CHARGE " + alice.getCharge();
            int color = alice.getCharge() == 1 ? 0xFF64DFFF : 0xFFFFA45E;
            font.drawInBatch(charge, -font.width(charge) / 2.0f, -20, color, true, pose.last().pose(), buffers,
                    Font.DisplayMode.NORMAL, 0x8808172A, event.getPackedLight());
        }
        int buffs = alice.getBuffMask();
        if (buffs != 0) {
            StringBuilder state = new StringBuilder();
            if ((buffs & 1) != 0) state.append("✦CRIT ");
            if ((buffs & 2) != 0) state.append("✧DMG ");
            if ((buffs & 4) != 0) state.append("GUARD");
            String status = state.toString().trim();
            font.drawInBatch(status, -font.width(status) / 2.0f, -31, 0xFFFFD878, true, pose.last().pose(), buffers,
                    Font.DisplayMode.NORMAL, 0x8808172A, event.getPackedLight());
        }
        pose.popPose();
    }
}
