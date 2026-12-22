package net.teramods.alicemod.client;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.teramods.alicemod.entity.BinahEntity;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public final class BinahRenderer extends GeoEntityRenderer<BinahEntity> {
    public BinahRenderer(EntityRendererProvider.Context context) {
        super(context, new BinahModel());
        this.withScale(BinahEntity.MODEL_SCALE);
        this.shadowRadius = 9.0F;
        this.addRenderLayer(new BinahEmissiveLayer(this));
    }
}
