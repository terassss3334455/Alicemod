package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.util.PrincessProjectileEntity;
import org.joml.Matrix4f;

/**
 * Per-element 3D projectile design. Styles do not share a billboard or merely recolor one sprite:
 * every elemental/space/void/reconstruction projectile has a different silhouette and motion.
 */
public final class PrincessProjectileRenderer extends EntityRenderer<PrincessProjectileEntity> {
    private static final ResourceLocation ENERGY = new ResourceLocation(AliceMOD.MODID, "textures/vfx/princess_energy.png");

    public PrincessProjectileRenderer(EntityRendererProvider.Context context) { super(context); }

    @Override
    public void render(PrincessProjectileEntity entity, float entityYaw, float partialTick,
                       PoseStack poseStack, MultiBufferSource buffers, int packedLight) {
        poseStack.pushPose();
        Vec3 velocity = entity.getDeltaMovement();
        if (velocity.lengthSqr() > 1.0E-5D) {
            Vec3 dir = velocity.normalize();
            poseStack.mulPose(Axis.YP.rotation((float)Math.atan2(-dir.x, dir.z)));
            poseStack.mulPose(Axis.XP.rotation((float)-Math.asin(Mth.clamp(dir.y, -1.0D, 1.0D))));
        } else {
            poseStack.mulPose(entityRenderDispatcher.cameraOrientation());
        }
        float time = entity.tickCount + partialTick;
        float pulse = 0.92F + 0.08F * Mth.sin(time * 0.37F);
        float scale = entity.getScale() * 0.68F * pulse;
        poseStack.scale(scale, scale, scale);

        var glow = buffers.getBuffer(RenderType.entityTranslucent(ENERGY));
        int style = entity.getStyle();
        switch (style) {
            case 0 -> drawFlame(poseStack, glow, time);
            case 1 -> drawIce(poseStack, glow, time);
            case 2 -> drawLightning(poseStack, glow, time);
            case 3 -> drawWind(poseStack, glow, time);
            case 4 -> drawLight(poseStack, glow, time);
            case 5 -> drawDark(poseStack, glow, time);
            case 6 -> drawSpace(poseStack, glow, time);
            case 7 -> drawVoid(poseStack, glow, time);
            default -> drawReconstruction(poseStack, buffers, time);
        }
        poseStack.popPose();
        super.render(entity, entityYaw, partialTick, poseStack, buffers, packedLight);
    }

    private static void drawFlame(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer out, float t) {
        float beat = 0.92F + 0.10F * Mth.sin(t * 0.55F);
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.95D * beat, 18, 12,
                1.0F, 0.92F, 0.55F, 0.98F, LightTexture.FULL_BRIGHT);
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0.02D, 0.52D * beat, 14, 10,
                1.0F, 0.45F, 0.10F, 0.92F, LightTexture.FULL_BRIGHT);
        for (int i = 0; i < 5; i++) {
            double phase = t * 0.13D + i * Math.PI * 0.4D;
            double radius = 0.52D + 0.12D * Math.sin(t * 0.21D + i);
            PrincessMesh.emitHelicalRibbon(pose, out, new Vec3(0, 0, -1.25D), new Vec3(0, 0, 1.35D),
                    radius, 0.10D, 1.2D + i * 0.15D, phase,
                    1.0F, 0.25F + i * 0.035F, 0.035F, 0.80F, 30);
        }
    }

    private static void drawIce(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer out, float t) {
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.42D, 14, 10,
                0.45F, 0.88F, 1.0F, 0.86F, LightTexture.FULL_BRIGHT);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0D + t * 0.012D;
            double x = Math.cos(a) * 0.55D, y = Math.sin(a) * 0.55D;
            pose.pushPose();
            pose.translate(x, y, ((i & 1) == 0 ? 0.12D : -0.12D));
            pose.mulPose(Axis.ZP.rotation((float)a));
            pose.mulPose(Axis.YP.rotation((float)(i * 0.27D + t * 0.018D)));
            emitCrystal(out, pose, 0.15F, 0.72F, 1.0F, 0.92F, 0.28F + (i % 3) * 0.06F, 0.95F);
            pose.popPose();
        }
        for (int i = 0; i < 3; i++) {
            PrincessMesh.emitHelicalRibbon(pose, out, new Vec3(0, 0, -0.95D), new Vec3(0, 0, 0.95D),
                    0.65D + i * 0.12D, 0.035D, 0.35D, t * 0.035D + i * 2.1D,
                    0.58F, 0.92F, 1.0F, 0.52F, 24);
        }
    }

    private static void drawLightning(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer out, float t) {
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.38D, 14, 9,
                0.74F, 0.92F, 1.0F, 0.96F, LightTexture.FULL_BRIGHT);
        for (int branch = 0; branch < 7; branch++) {
            double a = branch * Math.PI * 2.0D / 7.0D + t * 0.065D;
            double radius = 0.34D + (branch % 3) * 0.09D;
            Vec3 start = new Vec3(Math.cos(a) * 0.12D, Math.sin(a) * 0.12D, -1.25D);
            Vec3 end = new Vec3(Math.cos(a + 0.28D) * radius, Math.sin(a + 0.28D) * radius, 1.18D);
            PrincessMesh.emitHelicalRibbon(pose, out, start, end,
                    0.12D + branch * 0.012D, 0.035D, 3.4D + (branch % 2), t * 0.22D + branch,
                    0.45F, 0.88F, 1.0F, 0.96F, 28);
        }
    }

    private static void drawWind(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer out, float t) {
        for (int i = 0; i < 4; i++) {
            double phase = t * 0.08D + i * Math.PI * 0.5D;
            PrincessMesh.emitHelicalRibbon(pose, out, new Vec3(0, 0, -1.45D), new Vec3(0, 0, 1.45D),
                    0.48D + i * 0.13D, 0.15D, 1.8D + i * 0.18D, phase,
                    0.52F, 0.88F, 1.0F, 0.72F, 34);
        }
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.28D, 12, 8,
                0.8F, 0.96F, 1.0F, 0.55F, LightTexture.FULL_BRIGHT);
    }

    private static void drawLight(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer out, float t) {
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.82D, 20, 14,
                1.0F, 0.98F, 0.82F, 0.98F, LightTexture.FULL_BRIGHT);
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.37D, 16, 10,
                1.0F, 1.0F, 1.0F, 1.0F, LightTexture.FULL_BRIGHT);
        for (int i = 0; i < 3; i++) {
            PrincessMesh.emitHelicalRibbon(pose, out, new Vec3(0, 0, -1.1D), new Vec3(0, 0, 1.1D),
                    0.9D + i * 0.14D, 0.04D, 0.75D, t * (i % 2 == 0 ? 0.035D : -0.04D) + i,
                    1.0F, 0.96F, 0.72F, 0.90F, 32);
        }
    }

    private static void drawDark(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer out, float t) {
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.82D, 18, 12,
                0.045F, 0.035F, 0.16F, 0.98F, LightTexture.FULL_BRIGHT);
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.53D, 18, 12,
                0.16F, 0.10F, 0.36F, 0.90F, LightTexture.FULL_BRIGHT);
        for (int i = 0; i < 6; i++) {
            double a = i * Math.PI / 3.0D - t * 0.024D;
            Vec3 start = new Vec3(Math.cos(a) * 0.55D, Math.sin(a) * 0.55D, -1.0D);
            Vec3 end = new Vec3(Math.cos(a + 0.4D) * 0.85D, Math.sin(a + 0.4D) * 0.85D, 1.0D);
            PrincessMesh.emitHelicalRibbon(pose, out, start, end, 0.15D, 0.085D,
                    1.15D, a + t * 0.03D, 0.44F, 0.20F, 0.82F, 0.78F, 26);
        }
    }

    private static void drawSpace(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer out, float t) {
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.44D, 18, 12,
                0.3F, 0.72F, 1.0F, 0.88F, LightTexture.FULL_BRIGHT);
        for (int ring = 0; ring < 3; ring++) {
            double radius = 0.72D + ring * 0.22D;
            PrincessMesh.emitHelicalRibbon(pose, out, new Vec3(0, 0, -0.14D), new Vec3(0, 0, 0.14D),
                    radius, 0.06D, 1.0D, t * (ring % 2 == 0 ? 0.04D : -0.05D) + ring * 1.7D,
                    0.24F, 0.66F + ring * 0.08F, 1.0F, 0.84F, 40);
        }
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0D + t * 0.03D;
            pose.pushPose();
            pose.translate(Math.cos(a) * 1.1D, Math.sin(a) * 1.1D, 0);
            pose.mulPose(Axis.ZP.rotation((float)a));
            emitCrystal(out, pose, 0.2F, 0.76F, 1.0F, 0.86F, 0.11F, 0.50F);
            pose.popPose();
        }
    }

    private static void drawVoid(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer out, float t) {
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.86D, 20, 12,
                0.008F, 0.004F, 0.018F, 1.0F, LightTexture.FULL_BRIGHT);
        for (int i = 0; i < 9; i++) {
            double a = i * Math.PI * 2.0D / 9.0D + t * 0.018D;
            pose.pushPose();
            pose.translate(Math.cos(a) * (0.92D + 0.08D * Math.sin(t * 0.12D + i)),
                    Math.sin(a) * (0.92D + 0.08D * Math.cos(t * 0.14D + i)),
                    Math.sin(a * 2.0D) * 0.16D);
            pose.mulPose(Axis.ZP.rotation((float)a));
            emitCrystal(out, pose, 0.28F, 0.08F, 0.52F, 0.94F, 0.2F, 0.62F);
            pose.popPose();
        }
        for (int i = 0; i < 3; i++) {
            PrincessMesh.emitHelicalRibbon(pose, out, new Vec3(0, 0, -1.0D), new Vec3(0, 0, 1.0D),
                    1.0D + i * 0.13D, 0.045D, 0.8D, -t * 0.04D + i,
                    0.38F, 0.1F, 0.72F, 0.72F, 28);
        }
    }

    private static void drawReconstruction(PoseStack pose, MultiBufferSource buffers, float t) {
        // Actual vanilla block models, not a generic colored orb: shards inherit the stone atlas/model.
        var blockRenderer = Minecraft.getInstance().getBlockRenderer();
        for (int i = 0; i < 7; i++) {
            double a = i * Math.PI * 2.0D / 7.0D + t * 0.025D;
            pose.pushPose();
            pose.translate(Math.cos(a) * 0.62D, Math.sin(a * 1.7D) * 0.52D, Math.sin(a) * 0.62D);
            pose.mulPose(Axis.YP.rotation((float)(a + t * 0.015D)));
            pose.mulPose(Axis.XP.rotation((float)(t * 0.02D + i * 0.61D)));
            float s = 0.16F + (i % 3) * 0.035F;
            pose.scale(s, s, s);
            blockRenderer.renderSingleBlock(Blocks.STONE.defaultBlockState(), pose, buffers,
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
        var out = buffers.getBuffer(RenderType.entityTranslucent(ENERGY));
        PrincessMesh.emitTexturedSphere(pose, out, 0, 0, 0, 0.34D, 14, 10,
                0.54F, 0.88F, 1.0F, 0.90F, LightTexture.FULL_BRIGHT);
    }

    /** Faceted six-sided shard; orientation is supplied by the caller's PoseStack. */
    private static void emitCrystal(com.mojang.blaze3d.vertex.VertexConsumer out, PoseStack pose,
                                    float red, float green, float blue, float alpha, float halfWidth, float length) {
        Matrix4f matrix = pose.last().pose();
        float z0 = -length * 0.5F, z1 = length * 0.5F;
        float[][] base = {
                {-halfWidth, -halfWidth * 0.55F}, {0.0F, -halfWidth * 0.76F},
                {halfWidth, -halfWidth * 0.55F}, {halfWidth, halfWidth * 0.55F},
                {0.0F, halfWidth * 0.76F}, {-halfWidth, halfWidth * 0.55F}
        };
        // RenderType.entityTranslucent consumes quads: each triangular facet is encoded as a
        // four-vertex degenerate quad so no partial primitive is left in the shared buffer.
        for (int i = 0; i < base.length; i++) {
            float[] a = base[i], b = base[(i + 1) % base.length];
            point(out, matrix, 0, 0, z1, red, green, blue, alpha);
            point(out, matrix, a[0], a[1], z0, red * 0.58F, green * 0.82F, blue, alpha);
            point(out, matrix, b[0], b[1], z0, red * 0.88F, green, blue, alpha);
            point(out, matrix, 0, 0, z1, red, green, blue, alpha);
        }
    }

    private static void point(com.mojang.blaze3d.vertex.VertexConsumer out, Matrix4f matrix,
                              float x, float y, float z, float r, float g, float b, float a) {
        out.vertex(matrix, x, y, z).color(r, g, b, a).uv(0.5F, 0.5F)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(0.0F, 0.0F, 1.0F).endVertex();
    }

    @Override public ResourceLocation getTextureLocation(PrincessProjectileEntity entity) { return ENERGY; }
}
