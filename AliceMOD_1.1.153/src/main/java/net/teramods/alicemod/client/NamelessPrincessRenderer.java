package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.teramods.alicemod.entity.NamelessPrincessEntity;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public final class NamelessPrincessRenderer extends GeoEntityRenderer<NamelessPrincessEntity> {
    public NamelessPrincessRenderer(EntityRendererProvider.Context context) {
        super(context, new NamelessPrincessModel());
        shadowRadius = 0.34F;
    }

    @Override public void render(NamelessPrincessEntity entity, float entityYaw, float partialTick,
                                 PoseStack poseStack, MultiBufferSource bufferSource, int packedLight) {
        super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
        NamelessPrincessVfxRenderer.renderVfx(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
    }
}
