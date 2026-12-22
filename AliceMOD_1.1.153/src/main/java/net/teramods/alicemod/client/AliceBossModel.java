package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceBossEntity;
import software.bernie.geckolib.model.GeoModel;

public final class AliceBossModel extends GeoModel<AliceBossEntity> {
    private static final ResourceLocation GEO = new ResourceLocation(AliceMOD.MODID, "geo/alice.geo.json");
    private static final ResourceLocation TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/alice.png");
    private static final ResourceLocation ANIMATION = new ResourceLocation(AliceMOD.MODID, "animations/alice.animation.json");
    @Override public ResourceLocation getModelResource(AliceBossEntity entity) { return GEO; }
    @Override public ResourceLocation getTextureResource(AliceBossEntity entity) { return TEXTURE; }
    @Override public ResourceLocation getAnimationResource(AliceBossEntity entity) { return ANIMATION; }
}
