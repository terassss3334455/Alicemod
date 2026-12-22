package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.BinahEntity;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;
import software.bernie.geckolib.renderer.GeoRenderer;

/** Fullbright second pass for every yellow/gold texel in the original Binah texture. */
public final class BinahEmissiveLayer extends GeoRenderLayer<BinahEntity> {
    private static final ResourceLocation EMISSIVE = new ResourceLocation(AliceMOD.MODID, "textures/entity/binah_emissive.png");

    public BinahEmissiveLayer(GeoRenderer<BinahEntity> renderer) {
        super(renderer);
    }

    @Override
    public void render(PoseStack poseStack, BinahEntity animatable, BakedGeoModel bakedModel,
                       RenderType renderType, MultiBufferSource bufferSource, VertexConsumer buffer,
                       float partialTick, int packedLight, int packedOverlay) {
        RenderType glow = RenderType.eyes(EMISSIVE);
        getRenderer().reRender(getDefaultBakedModel(animatable), poseStack, bufferSource, animatable,
                glow, bufferSource.getBuffer(glow), partialTick, LightTexture.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, 1.0F);
    }
}
