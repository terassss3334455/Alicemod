package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceUltimateRailgunEntity;
import software.bernie.geckolib.model.GeoModel;

public final class AliceUltimateRailgunModel extends GeoModel<AliceUltimateRailgunEntity> {
    private static final ResourceLocation GEO = new ResourceLocation(AliceMOD.MODID, "geo/alice_ultimate_railgun.geo.json");
    private static final ResourceLocation TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/alice.png");
    private static final ResourceLocation ANIMATION = new ResourceLocation(AliceMOD.MODID, "animations/alice_ultimate_railgun.animation.json");
    @Override public ResourceLocation getModelResource(AliceUltimateRailgunEntity entity) { return GEO; }
    @Override public ResourceLocation getTextureResource(AliceUltimateRailgunEntity entity) { return TEXTURE; }
    @Override public ResourceLocation getAnimationResource(AliceUltimateRailgunEntity entity) { return ANIMATION; }
}
