package net.teramods.alicemod.sovereign;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/** A compact, animated electric cage around the entity being carried. */
public final class SovereignDeletionRideRenderer extends EntityRenderer<SovereignDeletionRideEntity> {
    public SovereignDeletionRideRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.shadowRadius = 0.0F;
    }

    @Override
    public void render(SovereignDeletionRideEntity entity, float entityYaw, float partialTick,
                       PoseStack poseStack, MultiBufferSource buffers, int packedLight) {
        poseStack.pushPose();
        // EntityRenderDispatcher already translated the pose to this entity's camera-relative origin.
        poseStack.translate(0.0D, 0.56D, 0.0D);
        Matrix4f matrix = poseStack.last().pose();
        VertexConsumer consumer = buffers.getBuffer(RenderType.lightning());
        float time = (entity.tickCount + partialTick) * 0.11F;
        float height = Math.max(1.25F, entity.getBbHeight() - 0.18F);
        for (int strand = 0; strand < 7; strand++) {
            float angle = time + (float) (Math.PI * 2.0D * strand / 7.0D);
            float radius = 0.34F + (strand % 2) * 0.12F;
            float px = (float) Math.cos(angle) * radius;
            float pz = (float) Math.sin(angle) * radius;
            for (int step = 0; step < 5; step++) {
                float y1 = height * step / 5.0F;
                float y2 = height * (step + 1) / 5.0F;
                float wobble = (float) Math.sin(time * 2.1F + strand * 1.7F + step * 2.4F) * 0.14F;
                float x1 = px + wobble;
                float z1 = pz - wobble * 0.55F;
                float x2 = px - wobble * 0.78F + (float) Math.cos(angle + step) * 0.09F;
                float z2 = pz + wobble * 0.72F + (float) Math.sin(angle + step) * 0.09F;
                float width = 0.025F + ((strand + step) % 3) * 0.008F;
                float r = (step % 2 == 0) ? 0.58F : 0.82F;
                float g = (step % 2 == 0) ? 0.82F : 0.95F;
                quad(consumer, matrix, x1 - width, y1, z1, x1 + width, y1, z1,
                        x2 + width, y2, z2, x2 - width, y2, z2, r, g, 1.0F, 0.92F);
                quad(consumer, matrix, x1, y1, z1 - width, x1, y1, z1 + width,
                        x2, y2, z2 + width, x2, y2, z2 - width, 0.92F, 0.98F, 1.0F, 0.84F);
            }
        }
        poseStack.popPose();
        super.render(entity, entityYaw, partialTick, poseStack, buffers, packedLight);
    }

    private static void quad(VertexConsumer consumer, Matrix4f matrix,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float x4, float y4, float z4,
                             float r, float g, float b, float a) {
        int ri = (int) (r * 255.0F), gi = (int) (g * 255.0F), bi = (int) (b * 255.0F), ai = (int) (a * 255.0F);
        consumer.vertex(matrix, x1, y1, z1).color(ri, gi, bi, ai).endVertex();
        consumer.vertex(matrix, x2, y2, z2).color(ri, gi, bi, ai).endVertex();
        consumer.vertex(matrix, x3, y3, z3).color(ri, gi, bi, ai).endVertex();
        consumer.vertex(matrix, x4, y4, z4).color(ri, gi, bi, ai).endVertex();
    }

    @Override
    public ResourceLocation getTextureLocation(SovereignDeletionRideEntity entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
