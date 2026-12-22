package net.teramods.alicemod.client;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.teramods.alicemod.entity.AliceAvatarEntity;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import software.bernie.geckolib.renderer.layer.BlockAndItemGeoLayer;

/**
 * Alice's controller is deliberately invisible as a world entity. The exact same renderer is
 * invoked from RenderPlayerEvent.Pre so the real player is replaced by this Geo model in-place.
 */
public final class AliceAvatarRenderer extends GeoEntityRenderer<AliceAvatarEntity> {
    public AliceAvatarRenderer(EntityRendererProvider.Context context) {
        super(context, new AliceAvatarModel());
        this.shadowRadius = 0.0F;
        addRenderLayer(new BlockAndItemGeoLayer<>(this) {
            @Override
            protected ItemStack getStackForBone(GeoBone bone, AliceAvatarEntity avatar) {
                boolean rightIsMain = avatar.getMainArm() == HumanoidArm.RIGHT;
                return switch (bone.getName()) {
                    case "RightHandItem" -> rightIsMain ? avatar.getMainHandItem() : avatar.getOffhandItem();
                    case "LeftHandItem" -> rightIsMain ? avatar.getOffhandItem() : avatar.getMainHandItem();
                    default -> null;
                };
            }

            @Override
            protected ItemDisplayContext getTransformTypeForStack(GeoBone bone, ItemStack stack,
                                                                    AliceAvatarEntity avatar) {
                return "RightHandItem".equals(bone.getName())
                        ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                        : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            }
        });
    }

    /** Suppress the controller's standalone world render; it is drawn only over the real player. */
    @Override
    public void render(AliceAvatarEntity entity, float entityYaw, float partialTick,
                       com.mojang.blaze3d.vertex.PoseStack poseStack,
                       net.minecraft.client.renderer.MultiBufferSource bufferSource, int packedLight) {
        // Controller entities remain invisible; only an explicit AliceMOD render pass may draw them.
        if (entity == null || !entity.isActorRenderPass()) return;
        super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
        DivineAegisPresenceRenderer.render(entity, partialTick, poseStack, bufferSource, packedLight);
    }

    /** Render the Alice model in the already-positioned player render pass. */
    public void renderAsPlayer(AliceAvatarEntity entity, float entityYaw, float partialTick,
                               com.mojang.blaze3d.vertex.PoseStack poseStack,
                               net.minecraft.client.renderer.MultiBufferSource bufferSource, int packedLight) {
        super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
        DivineAegisPresenceRenderer.render(entity, partialTick, poseStack, bufferSource, packedLight);
    }
}
