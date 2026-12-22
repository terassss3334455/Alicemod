package net.teramods.alicemod.client;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.teramods.alicemod.entity.AliceBossEntity;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public final class AliceBossRenderer extends GeoEntityRenderer<AliceBossEntity> {
    public AliceBossRenderer(EntityRendererProvider.Context context) {
        super(context, new AliceBossModel());
        this.shadowRadius = 0.42F;
    }
}
