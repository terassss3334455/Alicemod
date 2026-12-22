package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.NamelessPrincessEntity;
import software.bernie.geckolib.model.GeoModel;

/**
 * The Nameless Princess is Alice: use the exact original Alice geometry, texture and
 * animation atlas. Sovereign VFX are rendered as separate overlays around this model.
 */
public final class NamelessPrincessModel extends GeoModel<NamelessPrincessEntity> {
    private static final ResourceLocation GEO = new ResourceLocation(AliceMOD.MODID, "geo/alice.geo.json");
    private static final ResourceLocation TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/alice.png");
    private static final ResourceLocation ANIMATION = new ResourceLocation(AliceMOD.MODID, "animations/alice.animation.json");

    @Override public ResourceLocation getModelResource(NamelessPrincessEntity entity) { return GEO; }
    @Override public ResourceLocation getTextureResource(NamelessPrincessEntity entity) { return TEXTURE; }
    @Override public ResourceLocation getAnimationResource(NamelessPrincessEntity entity) { return ANIMATION; }
}
