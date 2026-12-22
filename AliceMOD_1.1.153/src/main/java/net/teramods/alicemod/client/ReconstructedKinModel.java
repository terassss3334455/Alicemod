package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.ReconstructedKinEntity;
import software.bernie.geckolib.model.GeoModel;

/** Custom core-and-tendril body for Reconstructed Kin; no Shadow Creature model is reused. */
public final class ReconstructedKinModel extends GeoModel<ReconstructedKinEntity> {
    private static final ResourceLocation GEO = new ResourceLocation(AliceMOD.MODID, "geo/reconstructed_kin.geo.json");
    private static final ResourceLocation TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/reconstructed_kin.png");
    private static final ResourceLocation ANIMATION = new ResourceLocation(AliceMOD.MODID, "animations/reconstructed_kin.animation.json");
    @Override public ResourceLocation getModelResource(ReconstructedKinEntity entity) { return GEO; }
    @Override public ResourceLocation getTextureResource(ReconstructedKinEntity entity) { return TEXTURE; }
    @Override public ResourceLocation getAnimationResource(ReconstructedKinEntity entity) { return ANIMATION; }
}
