package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.BinahEntity;
import net.teramods.alicemod.entity.BinahHitboxLayout;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.model.GeoModel;

/** Renders the user's original Binah geo unchanged; synchronized joint transforms mirror server hitboxes. */
public final class BinahModel extends GeoModel<BinahEntity> {
    private static final ResourceLocation GEO = new ResourceLocation(AliceMOD.MODID, "geo/binah.geo.json");
    private static final ResourceLocation TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/binah.png");
    private static final ResourceLocation ANIMATION = new ResourceLocation(AliceMOD.MODID, "animations/binah.animation.json");

    @Override public ResourceLocation getModelResource(BinahEntity entity) { return GEO; }
    @Override public ResourceLocation getTextureResource(BinahEntity entity) { return TEXTURE; }
    @Override public ResourceLocation getAnimationResource(BinahEntity entity) { return ANIMATION; }

    @Override
    public void setCustomAnimations(BinahEntity entity, long instanceId, AnimationState<BinahEntity> animationState) {
        super.setCustomAnimations(entity, instanceId, animationState);
        var root = getAnimationProcessor().getBone("bone582");
        if (root != null) {
            root.setRotY(Mth.HALF_PI); // Original mesh points along +X; turn its head toward entity forward.
            root.setPosX(BinahEntity.ROOT_MODEL_POS_X_PIXELS);
            root.setPosY(BinahEntity.ROOT_MODEL_POS_Y_PIXELS);
            root.setPosZ(BinahEntity.ROOT_MODEL_POS_Z_PIXELS);
        }
        // Preserve each original Bedrock pivot. The emerge/burrow displacement is an additive
        // translation from that authored location, not an absolute replacement of the pivot.
        applyJoint(entity, "bone404", 0, -71.8F);
        applyJoint(entity, "bone236", 1, -50.4F);
        applyJoint(entity, "bone237", 2, -20.4F);
        applyJoint(entity, "bone580", 3, -BinahEntity.HEAD_NECK_DROP_PIXELS);
        var weakPoint = getAnimationProcessor().getBone("bone63");
        if (weakPoint != null) weakPoint.setRotZ(entity.getWeakPointAnimationRollForClient() * Mth.DEG_TO_RAD);

        for (BinahHitboxLayout.Spec spec : BinahHitboxLayout.SPECS) {
            if (spec.plateIndex() < 0) continue;
            var plate = getAnimationProcessor().getBone(spec.bone());
            if (plate != null) plate.setHidden(entity.isPlateBroken(spec.plateIndex()));
        }
    }

    private void applyJoint(BinahEntity entity, String name, int section, float authoredPivotY) {
        var bone = getAnimationProcessor().getBone(name);
        if (bone == null) return;
        bone.setPosY(authoredPivotY + entity.getSectionYOffsetPixels(section));
        bone.setRotZ(entity.getSectionAnimationRollForClient(section) * Mth.DEG_TO_RAD);
    }
}
