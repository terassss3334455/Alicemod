package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.teramods.alicemod.AliceMOD;
import org.joml.Matrix4f;

/**
 * Renders the source blade image as one flat textured plane. No GeckoLib GeoModel or
 * 3-D sword geometry is involved; only the erasure-like edge aura is built from quads.
 */
public final class DigitalSeveranceBladeSpriteRenderer extends BlockEntityWithoutLevelRenderer {
    private static final ResourceLocation SPRITE = new ResourceLocation(AliceMOD.MODID,
            "textures/item/digital_severance_blade_item.png");

    public DigitalSeveranceBladeSpriteRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack poseStack,
                             MultiBufferSource buffers, int packedLight, int packedOverlay) {
        if (stack.isEmpty()) return;
        poseStack.pushPose();
        try {
            // The source texture is rendered pixel-for-pixel on one flat plane (1:4 aspect).
            // In hand contexts the lower pommel/handle is the grip anchor, so translate the
            // blade upward instead of placing the sword's midpoint inside the player's palm.
            boolean held = context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                    || context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                    || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                    || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            if (held) poseStack.translate(0.0D, 0.47D, 0.0D);
            poseStack.scale(0.25F, 0.98F, 1.0F);
            Matrix4f matrix = poseStack.last().pose();
            VertexConsumer sprite = buffers.getBuffer(RenderType.entityTranslucent(SPRITE));
            int glowLight = LightTexture.FULL_BRIGHT;
            sprite.vertex(matrix, -0.5F, -0.5F, 0.0F).color(255,255,255,255).uv(0.0F,1.0F)
                    .overlayCoords(packedOverlay).uv2(glowLight).normal(0.0F,0.0F,1.0F).endVertex();
            sprite.vertex(matrix, 0.5F, -0.5F, 0.0F).color(255,255,255,255).uv(1.0F,1.0F)
                    .overlayCoords(packedOverlay).uv2(glowLight).normal(0.0F,0.0F,1.0F).endVertex();
            sprite.vertex(matrix, 0.5F, 0.5F, 0.0F).color(255,255,255,255).uv(1.0F,0.0F)
                    .overlayCoords(packedOverlay).uv2(glowLight).normal(0.0F,0.0F,1.0F).endVertex();
            sprite.vertex(matrix, -0.5F, 0.5F, 0.0F).color(255,255,255,255).uv(0.0F,0.0F)
                    .overlayCoords(packedOverlay).uv2(glowLight).normal(0.0F,0.0F,1.0F).endVertex();

            renderErasureEdgeAura(buffers, matrix, (float)(Util.getMillis() * 0.001D));
        } finally {
            poseStack.popPose();
        }
    }

    private static void renderErasureEdgeAura(MultiBufferSource buffers, Matrix4f matrix, float time) {
        VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
        float pulse = 0.48F + 0.25F * (float)Math.sin(time * 3.1F);
        // Two cyan-violet rails track the long blade edges; the staggered segments create a moving current.
        for (int side : new int[]{-1, 1}) {
            for (int i = 0; i < 5; i++) {
                float y0 = -0.43F + i * 0.205F;
                float y1 = y0 + 0.155F;
                float flicker = 0.012F * (float)Math.sin(time * 5.0F + i * 1.7F + side);
                float x = side * (0.535F + flicker);
                float width = 0.010F + 0.004F * (float)Math.sin(time * 4.0F + i);
                float cyan = (i % 2 == 0) ? 0.20F : 0.58F;
                float violet = (i % 2 == 0) ? 0.92F : 0.40F;
                auraQuad(glow,matrix,x-width,y0,0.008F,x+width,y0,0.008F,
                        x+width*0.55F,y1,0.008F,x-width*0.55F,y1,0.008F,
                        0.30F,cyan,1.0F,pulse);
                auraQuad(glow,matrix,side*0.51F,y0+0.035F,-0.006F,side*0.50F,y0+0.035F,-0.006F,
                        side*0.48F,y1-0.02F,-0.006F,side*0.49F,y1-0.02F,-0.006F,
                        violet,0.28F,1.0F,pulse*0.42F);
            }
        }
        // Small drifting data shards stay on the sprite plane, so the sword is still a flat image.
        for (int i = 0; i < 6; i++) {
            float phase = time * (0.75F + i * 0.035F) + i * 1.0471976F;
            float x = (i % 2 == 0 ? -1.0F : 1.0F) * (0.56F + 0.018F * (float)Math.sin(phase));
            float y = -0.34F + i * 0.132F + 0.024F * (float)Math.sin(phase * 1.4F);
            float size = 0.018F + 0.007F * (float)Math.sin(phase * 2.0F);
            float a = 0.38F + 0.28F * (float)Math.sin(phase);
            float r = i % 2 == 0 ? 0.22F : 0.68F;
            float g = i % 2 == 0 ? 0.86F : 0.28F;
            float b = 1.0F;
            auraTriangle(glow,matrix,x,y+size,0.012F,x+size,y,0.012F,x,y-size,0.012F,r,g,b,a);
            auraTriangle(glow,matrix,x,y+size,0.012F,x-size,y,0.012F,x,y-size,0.012F,r,g,b,a*0.78F);
        }
    }

    private static void auraTriangle(VertexConsumer out, Matrix4f m,
                                     float ax,float ay,float az,float bx,float by,float bz,float cx,float cy,float cz,
                                     float r,float g,float b,float a) {
        out.vertex(m,ax,ay,az).color(r,g,b,a).endVertex();
        out.vertex(m,bx,by,bz).color(r,g,b,a).endVertex();
        out.vertex(m,cx,cy,cz).color(r,g,b,a).endVertex();
    }

    private static void auraQuad(VertexConsumer out, Matrix4f m,
                                 float ax,float ay,float az,float bx,float by,float bz,
                                 float cx,float cy,float cz,float dx,float dy,float dz,
                                 float r,float g,float b,float a) {
        auraTriangle(out,m,ax,ay,az,bx,by,bz,cx,cy,cz,r,g,b,a);
        auraTriangle(out,m,ax,ay,az,cx,cy,cz,dx,dy,dz,r,g,b,a);
    }
}
