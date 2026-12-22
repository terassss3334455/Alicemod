package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceGraveEntity;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import com.mojang.blaze3d.vertex.VertexConsumer;

/** Memorial marker with a textured AliceMOD plaque over a compact obsidian base. */
public class AliceGraveRenderer extends EntityRenderer<AliceGraveEntity> {
    private static final ResourceLocation PLAQUE = new ResourceLocation(AliceMOD.MODID, "textures/entity/alice_grave.png");
    private final BlockRenderDispatcher blocks;

    public AliceGraveRenderer(EntityRendererProvider.Context context) {
        super(context);
        blocks = context.getBlockRenderDispatcher();
        shadowRadius = 0.1f;
    }

    @Override
    public void render(AliceGraveEntity entity, float yaw, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light) {
        pose.pushPose();
        pose.translate(-0.5, 0, -0.5);
        blocks.renderSingleBlock(Blocks.CRYING_OBSIDIAN.defaultBlockState(), pose, buffers, light, OverlayTexture.NO_OVERLAY);
        pose.translate(0, 1, 0);
        blocks.renderSingleBlock(Blocks.AMETHYST_BLOCK.defaultBlockState(), pose, buffers, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();

        // The memorial sigil faces the viewer so it remains legible from every approach.
        pose.pushPose();
        pose.translate(0.0, 1.58, 0.0);
        pose.mulPose(entityRenderDispatcher.cameraOrientation());
        pose.scale(0.86f, 0.86f, 0.86f);
        VertexConsumer consumer = buffers.getBuffer(RenderType.entityCutoutNoCull(PLAQUE));
        Matrix4f matrix = pose.last().pose();
        Matrix3f normal = pose.last().normal();
        float half = 0.5f;
        vertex(consumer, matrix, normal, light, -half, -half, 0, 1);
        vertex(consumer, matrix, normal, light, half, -half, 1, 1);
        vertex(consumer, matrix, normal, light, half, half, 1, 0);
        vertex(consumer, matrix, normal, light, -half, half, 0, 0);
        pose.popPose();
        super.render(entity, yaw, partialTick, pose, buffers, light);
    }

    private static void vertex(VertexConsumer out, Matrix4f pose, Matrix3f normal, int light,
                               float x, float y, float u, float v) {
        out.vertex(pose, x, y, 0).color(255, 255, 255, 255).uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0, 0, 1).endVertex();
    }

    @Override
    public ResourceLocation getTextureLocation(AliceGraveEntity entity) { return PLAQUE; }
}
