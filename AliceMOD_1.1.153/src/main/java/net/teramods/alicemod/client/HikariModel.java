package net.teramods.alicemod.client;

import net.minecraft.resources.ResourceLocation;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.item.HikariItem;
import software.bernie.geckolib.model.GeoModel;

/** GeckoLib model resources for the Hikari item. */
public class HikariModel extends GeoModel<HikariItem> {
    @Override
    public ResourceLocation getModelResource(HikariItem item) {
        // GeckoLib 4 discovers baked geometry from the assets/<namespace>/geo directory.
        // The supplied geometry is already present at assets/alicemod/geo/hikari.geo.json.
        return new ResourceLocation(AliceMOD.MODID, "geo/hikari.geo.json");
    }

    @Override
    public ResourceLocation getTextureResource(HikariItem item) {
        return new ResourceLocation(AliceMOD.MODID, "textures/item/hikari_model.png");
    }

    @Override
    public ResourceLocation getAnimationResource(HikariItem item) {
        return new ResourceLocation(AliceMOD.MODID, "geckolib/animations/item/hikari.animation.json");
    }
}
