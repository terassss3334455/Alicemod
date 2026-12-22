package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.ReconstructedKinEntity;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public final class ReconstructedKinRenderer extends GeoEntityRenderer<ReconstructedKinEntity> {
    private static final ResourceLocation CORE = new ResourceLocation(AliceMOD.MODID, "textures/vfx/kin_core.png");
    public ReconstructedKinRenderer(EntityRendererProvider.Context context) {
        super(context, new ReconstructedKinModel());
        shadowRadius = 1.15F;
        withScale(0.82F);
    }

    @Override public void render(ReconstructedKinEntity entity, float entityYaw, float partialTick,
                                 PoseStack poseStack, MultiBufferSource buffers, int packedLight) {
        super.render(entity, entityYaw, partialTick, poseStack, buffers, packedLight);
        poseStack.pushPose();
        float age = entity.tickCount + partialTick;
        float pulse = 0.92F + 0.08F * Mth.sin(age * 0.24F);
        poseStack.translate(0.0D, 1.05D, 0.0D);
        poseStack.scale(0.58F * pulse, 0.58F * pulse, 0.58F * pulse);
        poseStack.mulPose(Axis.YP.rotation(age * 0.018F));
        PrincessMesh.emitTexturedSphere(poseStack, buffers.getBuffer(RenderType.entityTranslucent(CORE)),
                0.0D, 0.0D, 0.0D, 0.9D, 28, 16, 0.42F, 0.88F, 1.0F, 0.82F, LightTexture.FULL_BRIGHT);
        poseStack.popPose();
    }
}
