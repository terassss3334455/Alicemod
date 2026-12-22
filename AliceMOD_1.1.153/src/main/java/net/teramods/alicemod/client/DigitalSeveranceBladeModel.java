package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.item.DigitalSeveranceBladeItem;
import software.bernie.geckolib.model.GeoModel;

/** Full-size model of the generated Digital Severance sword silhouette. */
public final class DigitalSeveranceBladeModel extends GeoModel<DigitalSeveranceBladeItem> {
    private static final ResourceLocation MODEL = new ResourceLocation(AliceMOD.MODID,
            "geo/item/digital_severance_blade.geo.json");
    private static final ResourceLocation TEXTURE = new ResourceLocation(AliceMOD.MODID,
            "textures/item/digital_severance_blade.png");
    private static final ResourceLocation ANIMATION = new ResourceLocation(AliceMOD.MODID,
            "animations/item/digital_severance_blade.animation.json");
    @Override public ResourceLocation getModelResource(DigitalSeveranceBladeItem item) { return MODEL; }
    @Override public ResourceLocation getTextureResource(DigitalSeveranceBladeItem item) { return TEXTURE; }
    @Override public ResourceLocation getAnimationResource(DigitalSeveranceBladeItem item) { return ANIMATION; }
}
