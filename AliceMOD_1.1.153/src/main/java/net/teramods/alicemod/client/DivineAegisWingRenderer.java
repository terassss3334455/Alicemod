package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceAvatarEntity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Large animated digital wings rendered as 3D translucent geometry on the player proxy. */
public final class DivineAegisWingRenderer {
    private static final ResourceLocation WING = new ResourceLocation(AliceMOD.MODID, "textures/entity/divine_aegis_wing.png");

    private DivineAegisWingRenderer() { }

    public static void render(AliceAvatarEntity entity, float partialTick, PoseStack poseStack,
                              MultiBufferSource buffers, int packedLight) {
        if (entity == null) return;
        boolean aegis = entity.isDivineAegisAppearance();
        boolean chestplate = entity.getItemBySlot(EquipmentSlot.CHEST).is(AliceMOD.NAMELESS_AEGIS_CHESTPLATE.get());
        if (!aegis && !chestplate) return;
        renderPair(entity.tickCount + partialTick, poseStack, buffers, packedLight);
    }


    /** Render the same wings on an untransformed player who only wears the Aegis chestplate. */
    public static void renderForPlayer(Player player, float partialTick, PoseStack poseStack,
                                       MultiBufferSource buffers, int packedLight) {
        if (player == null) return;
        boolean divine = ClientDivineAegisState.isActive(player.getUUID());
        boolean chestplate = player.getItemBySlot(EquipmentSlot.CHEST).is(AliceMOD.NAMELESS_AEGIS_CHESTPLATE.get());
        if (!divine && !chestplate) return;
        poseStack.pushPose();
        try {
            // Player render events are already translated to the feet origin.
            poseStack.translate(0.0D, 0.0D, 0.18D);
            renderPair(player.tickCount + partialTick, poseStack, buffers, packedLight);
        } finally {
            poseStack.popPose();
        }
    }

    private static void renderPair(float timeTicks, PoseStack poseStack, MultiBufferSource buffers,
                                   int packedLight) {
        float time = timeTicks * 0.105F;
        float flap = (float)Math.sin(time) * 12.0F;
        VertexConsumer consumer = buffers.getBuffer(RenderType.entityTranslucent(WING));
        renderWing(poseStack, consumer, packedLight, -1.0F, flap);
        renderWing(poseStack, consumer, packedLight, 1.0F, -flap);
    }

    private static void renderWing(PoseStack stack, VertexConsumer consumer, int light,
                                   float side, float flap) {
        stack.pushPose();
        try {
            stack.translate(side * 0.105D, 1.34D, 0.205D);
            stack.mulPose(Axis.ZP.rotationDegrees(side * (14.0F + flap * 0.72F)));
            stack.mulPose(Axis.YP.rotationDegrees(side * -8.0F));
            stack.mulPose(Axis.XP.rotationDegrees(4.0F + Math.abs(flap) * 0.10F));
            float[] p0 = {0.02F, 0.08F, 0.00F};
            float[] p1 = {side * 1.95F, 1.16F + flap * 0.006F, 0.015F};
            float[] p2 = {side * 1.72F, -0.92F, -0.025F};
            float[] p3 = {side * 0.10F, -0.27F, -0.045F};
            Matrix4f pose = stack.last().pose();
            Matrix3f normal = stack.last().normal();
            int overlay = OverlayTexture.NO_OVERLAY;
            // Two triangles preserve the full feather silhouette and let alpha in the texture
            // create the branching, fragmented edges without a rectangular wing plate.
            vertex(consumer, pose, normal, p0, side < 0 ? 1.0F : 0.0F, 1.0F, light, overlay);
            vertex(consumer, pose, normal, p1, side < 0 ? 0.0F : 1.0F, 0.0F, light, overlay);
            vertex(consumer, pose, normal, p2, side < 0 ? 0.0F : 1.0F, 1.0F, light, overlay);
            vertex(consumer, pose, normal, p0, side < 0 ? 1.0F : 0.0F, 1.0F, light, overlay);
            vertex(consumer, pose, normal, p2, side < 0 ? 0.0F : 1.0F, 1.0F, light, overlay);
            vertex(consumer, pose, normal, p3, side < 0 ? 1.0F : 0.0F, 0.68F, light, overlay);
        } finally {
            stack.popPose();
        }
    }

    private static void vertex(VertexConsumer consumer, Matrix4f pose, Matrix3f normal,
                               float[] point, float u, float v, int light, int overlay) {
        consumer.vertex(pose, point[0], point[1], point[2])
                .color(255, 255, 255, 244)
                .uv(u, v)
                .overlayCoords(overlay)
                .uv2(light)
                .normal(normal, 0.0F, 0.0F, 1.0F)
                .endVertex();
    }
}
