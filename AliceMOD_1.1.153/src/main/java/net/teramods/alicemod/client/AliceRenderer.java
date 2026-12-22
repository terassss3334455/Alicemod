package net.teramods.alicemod.client;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.teramods.alicemod.entity.AliceEntity;
import net.teramods.alicemod.util.AliceSummonDiagnostics;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public class AliceRenderer extends GeoEntityRenderer<AliceEntity> {
    public AliceRenderer(EntityRendererProvider.Context context) {
        super(context, new AliceModel());
        this.shadowRadius = 0.34f;
        if (AliceSummonDiagnostics.isEnabled()) {
            AliceSummonDiagnostics.log("CLIENT_RENDERER_CONSTRUCTED", "renderer=" + getClass().getName());
        }
    }

    @Override
    public boolean shouldRender(AliceEntity entity, Frustum camera, double camX, double camY, double camZ) {
        boolean visible = super.shouldRender(entity, camera, camX, camY, camZ);
        if (AliceSummonDiagnostics.isEnabled()) {
            AliceSummonDiagnostics.once("visibility:" + entity.getUUID(), "CLIENT_RENDER_VISIBILITY",
                    "entity=" + AliceSummonDiagnostics.shortId(entity.getUUID()) + " shouldRender=" + visible
                            + " invisible=" + entity.isInvisible() + " alive=" + entity.isAlive());
        }
        return visible;
    }

    @Override
    public void render(AliceEntity entity, float entityYaw, float partialTicks, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight) {
        AliceSummonDiagnostics.clientRender(entity);
        super.render(entity, entityYaw, partialTicks, poseStack, bufferSource, packedLight);
    }
}
