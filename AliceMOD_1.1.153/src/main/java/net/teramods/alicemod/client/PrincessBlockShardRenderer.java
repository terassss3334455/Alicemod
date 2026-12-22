package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.entity.PrincessBlockShardEntity;

/** Renders the real Minecraft baked block model and atlas for each lifted fragment. */
public final class PrincessBlockShardRenderer extends EntityRenderer<PrincessBlockShardEntity> {
    private final BlockRenderDispatcher blocks;
    private static final float[][] TOWER_OBSIDIAN = {
            {0.012F,0.018F,0.045F},{0.025F,0.035F,0.085F},{0.045F,0.035F,0.105F},
            {0.075F,0.055F,0.16F},{0.025F,0.075F,0.12F},{0.035F,0.025F,0.07F}
    };
    private static final float[][] TOWER_CRYSTAL = {
            {0.06F,0.88F,1.0F},{0.18F,0.42F,1.0F},{0.72F,0.12F,0.92F},
            {0.12F,0.96F,0.74F},{0.46F,0.18F,0.98F},{0.20F,0.62F,1.0F}
    };
    private static final int TOWER_RING_SEGMENTS = 96;
    private static final float[] RING_COS = new float[TOWER_RING_SEGMENTS];
    private static final float[] RING_SIN = new float[TOWER_RING_SEGMENTS];
    private static final float[] RING_WOBBLE = new float[TOWER_RING_SEGMENTS];
    private static final float[] SPIRE_COS = {1.0F, 0.5F, -0.5F, -1.0F, -0.5F, 0.5F};
    private static final float[] SPIRE_SIN = {0.0F, 0.8660254F, 0.8660254F, 0.0F, -0.8660254F, -0.8660254F};
    static {
        for (int i = 0; i < TOWER_RING_SEGMENTS; i++) {
            double angle = i * Math.PI * 2.0D / TOWER_RING_SEGMENTS;
            RING_COS[i] = (float)Math.cos(angle);
            RING_SIN[i] = (float)Math.sin(angle);
            RING_WOBBLE[i] = 1.0F + 0.018F * (float)Math.sin(i * 0.73D);
        }
    }
    public PrincessBlockShardRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.blocks = context.getBlockRenderDispatcher();
        this.shadowRadius = 0.0F;
    }

    @Override public void render(PrincessBlockShardEntity entity, float yaw, float partial,
                                 PoseStack pose, MultiBufferSource buffers, int light) {
        // The giant centerpiece is one render-only anchor. Its mesh contains every ring and
        // orbiting crystal, so no child entities are ticked or tracked by the server.
        if (entity.isGiantTowerAnchor()) {
            pose.pushPose();
            renderMonumentalEndTower(pose, buffers, entity.tickCount + partial);
            pose.popPose();
            super.render(entity, yaw, partial, pose, buffers, light);
            return;
        }
        // Legacy mini-tower crystal anchors are intentionally invisible. The many old towers
        // remain as decorative block structures; only the new monumental tower gets crystals.
        if (entity.isCrystalAnchor()) return;
        pose.pushPose();
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(entity.getYRot() + entity.getSpin() * partial * 3.0F));
        pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(entity.getXRot()));
        pose.scale(1.02F, 1.02F, 1.02F);
        blocks.renderSingleBlock(entity.getDisplayState(), pose, buffers, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
        super.render(entity, yaw, partial, pose, buffers, light);
    }

    /**
     * A single-batch, 180-block-class gothic monument. The architecture is static while three
     * crystal belts counter-rotate around it. Existing decorative tower blocks are not touched.
     */
    private static void renderMonumentalEndTower(PoseStack pose, MultiBufferSource buffers, float age) {
        com.mojang.blaze3d.vertex.VertexConsumer out = buffers.getBuffer(net.minecraft.client.renderer.RenderType.lightning());
        org.joml.Matrix4f m = pose.last().pose();
        float pulse = 0.86F + 0.14F * (float)Math.sin(age * 0.035F);

        // Broad, stepped foundations and broken angular terraces establish a readable silhouette.
        drawTowerRing(out, m, 0.0F, 1.2F, 18.0F, 0.10F, 0.58F);
        drawTowerRing(out, m, 0.0F, 3.4F, 15.2F, -0.035F, 0.44F);
        drawTowerRing(out, m, 0.0F, 7.4F, 12.4F, 0.07F, 0.34F);
        drawTowerRing(out, m, 0.0F, 14.0F, 10.0F, -0.02F, 0.30F);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI * 2.0D / 8.0D + Math.PI / 8.0D;
            float x = (float)Math.cos(a) * (11.0F + (i % 2) * 1.2F);
            float z = (float)Math.sin(a) * (11.0F + (i % 2) * 1.2F);
            drawCrystalSpire(out, m, x, 10.0F, z, 1.55F, 21.0F + (i % 3) * 2.5F,
                    (float)a, TOWER_OBSIDIAN);
            // A cyan cut line on alternating buttresses creates a controlled, non-uniform rhythm.
            if ((i & 1) == 0) {
                vecQuad(out, m, x - 0.06F, 2.0F, z - 0.06F, x + 0.06F, 2.0F, z + 0.06F,
                        x + 0.06F, 28.0F, z + 0.06F, x - 0.06F, 28.0F, z - 0.06F,
                        0.05F, 0.62F, 0.82F, 0.62F);
            }
        }

        // Main monolith: four offset shafts and a single needle rise to a fractured crown.
        drawCrystalSpire(out, m, 0.0F, 81.0F, 0.0F, 3.65F, 145.0F, 0.07F, TOWER_OBSIDIAN);
        for (int i = 0; i < 4; i++) {
            double a = Math.PI * 0.25D + i * Math.PI * 0.5D;
            float x = (float)Math.cos(a) * 4.6F;
            float z = (float)Math.sin(a) * 4.6F;
            drawCrystalSpire(out, m, x, 74.0F + (i & 1) * 7.0F, z,
                    1.05F, 128.0F - (i % 2) * 9.0F, (float)a + 0.11F, TOWER_OBSIDIAN);
        }
        // Crown fins are deliberately uneven: a broken royal insignia, not a regular cage.
        for (int i = 0; i < 9; i++) {
            double a = i * Math.PI * 2.0D / 9.0D + 0.13D;
            float r = 5.4F + (i % 3) * 0.62F;
            drawCrystalSpire(out, m, (float)Math.cos(a) * r, 145.0F + (i % 4) * 3.4F,
                    (float)Math.sin(a) * r, 0.52F + (i % 2) * 0.16F,
                    18.0F + (i % 3) * 4.5F, (float)a, TOWER_CRYSTAL);
        }
        drawCrystalSpire(out, m, 0.0F, 162.0F, 0.0F, 1.22F, 36.0F, age * 0.0015F, TOWER_CRYSTAL);

        // Four large orbital rings at separated heights. Their motion is independent of the tower.
        drawTowerRing(out, m, 0.0F, 39.0F, 20.5F, age * 0.012F, 0.30F * pulse);
        drawTowerRing(out, m, 0.0F, 77.0F, 17.8F, -age * 0.009F, 0.38F * pulse);
        drawTowerRing(out, m, 0.0F, 116.0F, 14.7F, age * 0.015F, 0.34F * pulse);
        drawTowerRing(out, m, 0.0F, 149.0F, 10.4F, -age * 0.021F, 0.46F * pulse);

        // Only these 24 bespoke crystals orbit the one new giant tower; no separate entities.
        final int[] counts = {9, 8, 7};
        final float[] radii = {19.2F, 15.8F, 11.4F};
        final float[] heights = {42.0F, 94.0F, 137.0F};
        for (int band = 0; band < counts.length; band++) {
            int count = counts[band];
            float direction = (band == 1) ? -1.0F : 1.0F;
            float speed = 0.010F + band * 0.0045F;
            for (int i = 0; i < count; i++) {
                double a = age * speed * direction + i * Math.PI * 2.0D / count + band * 0.53D;
                float wobble = (float)Math.sin(a * 1.7D + band) * (0.9F + band * 0.18F);
                float x = (float)Math.cos(a) * radii[band];
                float z = (float)Math.sin(a) * radii[band];
                float y = heights[band] + wobble;
                float size = 0.54F + (i % 3) * 0.14F;
                float height = 3.0F + (i % 4) * 0.75F;
                drawCrystalSpire(out, m, x, y, z, size, height, (float)a + age * 0.004F, TOWER_CRYSTAL);
            }
        }

        // Four faint energy meridians connect the orbital bands back to the crown.
        for (int i = 0; i < 4; i++) {
            double a = i * Math.PI * 0.5D + 0.28D;
            float x = (float)Math.cos(a) * 4.12F;
            float z = (float)Math.sin(a) * 4.12F;
            float drift = (float)Math.sin(age * 0.018F + i) * 0.12F;
            vecQuad(out, m, x - 0.035F, 12.0F, z, x + 0.035F, 12.0F, z,
                    x + 0.035F + drift, 156.0F, z, x - 0.035F + drift, 156.0F, z,
                    0.07F, 0.55F, 0.78F, 0.42F);
        }
    }

    private static void drawTowerRing(com.mojang.blaze3d.vertex.VertexConsumer out, org.joml.Matrix4f m,
                                      float cx, float y, float radius, float rotation, float alpha) {
        float cosRotation = (float)Math.cos(rotation), sinRotation = (float)Math.sin(rotation);
        for (int i = 0; i < TOWER_RING_SEGMENTS; i++) {
            int next = (i + 1) % TOWER_RING_SEGMENTS;
            float cos0 = cosRotation * RING_COS[i] - sinRotation * RING_SIN[i];
            float sin0 = sinRotation * RING_COS[i] + cosRotation * RING_SIN[i];
            float cos1 = cosRotation * RING_COS[next] - sinRotation * RING_SIN[next];
            float sin1 = sinRotation * RING_COS[next] + cosRotation * RING_SIN[next];
            float wobble0 = RING_WOBBLE[i], wobble1 = RING_WOBBLE[next];
            float inner0 = radius * 0.978F * wobble0, outer0 = radius * 1.018F * wobble0;
            float inner1 = radius * 0.978F * wobble1, outer1 = radius * 1.018F * wobble1;
            float x0 = cx + cos0 * inner0, z0 = sin0 * inner0;
            float x1 = cx + cos0 * outer0, z1 = sin0 * outer0;
            float x2 = cx + cos1 * outer1, z2 = sin1 * outer1;
            float x3 = cx + cos1 * inner1, z3 = sin1 * inner1;
            int hue = i % 12;
            float r = hue < 4 ? 0.05F : (hue < 8 ? 0.42F : 0.10F);
            float g = hue < 4 ? 0.72F : (hue < 8 ? 0.08F : 0.94F);
            float b = hue < 4 ? 1.0F : (hue < 8 ? 0.86F : 0.68F);
            vecQuad(out, m, x0,y,z0, x1,y,z1, x2,y,z2, x3,y,z3, r,g,b,alpha);
        }
    }

    private static void drawCrystalSpire(com.mojang.blaze3d.vertex.VertexConsumer out, org.joml.Matrix4f m,
                                         float x, float y, float z, float radius, float height, float rotation,
                                         float[][] colors) {
        final int sides = 6;
        final float y0 = y - height * 0.48F;
        final float y1 = y - height * 0.26F;
        final float y2 = y + height * 0.13F;
        final float tipY = y + height * 0.58F;
        final float r0 = radius * 0.60F;
        final float r1 = radius;
        final float r2 = radius * 0.72F;
        float cosRotation = (float)Math.cos(rotation), sinRotation = (float)Math.sin(rotation);
        for (int side = 0; side < sides; side++) {
            int next = (side + 1) % sides;
            float c0 = cosRotation * SPIRE_COS[side] - sinRotation * SPIRE_SIN[side];
            float s0 = sinRotation * SPIRE_COS[side] + cosRotation * SPIRE_SIN[side];
            float c1 = cosRotation * SPIRE_COS[next] - sinRotation * SPIRE_SIN[next];
            float s1 = sinRotation * SPIRE_COS[next] + cosRotation * SPIRE_SIN[next];
            float x00 = x + c0 * r0, z00 = z + s0 * r0;
            float x01 = x + c1 * r0, z01 = z + s1 * r0;
            float x10 = x + c0 * r1, z10 = z + s0 * r1;
            float x11 = x + c1 * r1, z11 = z + s1 * r1;
            float x20 = x + c0 * r2, z20 = z + s0 * r2;
            float x21 = x + c1 * r2, z21 = z + s1 * r2;
            float[] c = colors[side % colors.length];
            float[] d = colors[(side + 2) % colors.length];
            vecTriangle(out, m, x00,y0,z00, x01,y0,z01, x,tipY,z, c[0],c[1],c[2], 0.96F);
            vecQuad(out, m, x00,y0,z00, x01,y0,z01, x11,y1,z11, x10,y1,z10,
                    d[0],d[1],d[2], 0.82F);
            vecQuad(out, m, x10,y1,z10, x11,y1,z11, x21,y2,z21, x20,y2,z20,
                    c[0],c[1],c[2], 0.88F);
            vecTriangle(out, m, x20,y2,z20, x21,y2,z21, x,tipY,z, c[0],c[1],c[2], 0.94F);
        }
    }

    private static void vecTriangle(com.mojang.blaze3d.vertex.VertexConsumer out, org.joml.Matrix4f m,
                                    float ax,float ay,float az,float bx,float by,float bz,float cx,float cy,float cz,
                                    float r,float g,float b,float a) {
        out.vertex(m,ax,ay,az).color(r,g,b,a).endVertex();
        out.vertex(m,bx,by,bz).color(r,g,b,a).endVertex();
        out.vertex(m,cx,cy,cz).color(r,g,b,a).endVertex();
    }
    private static void vecQuad(com.mojang.blaze3d.vertex.VertexConsumer out, org.joml.Matrix4f m,
                                float ax,float ay,float az,float bx,float by,float bz,
                                float cx,float cy,float cz,float dx,float dy,float dz,
                                float r,float g,float b,float a) {
        vecTriangle(out,m,ax,ay,az,bx,by,bz,cx,cy,cz,r,g,b,a);
        vecTriangle(out,m,ax,ay,az,cx,cy,cz,dx,dy,dz,r,g,b,a);
    }

    @Override public ResourceLocation getTextureLocation(PrincessBlockShardEntity entity) {
        return net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS;
    }
}
