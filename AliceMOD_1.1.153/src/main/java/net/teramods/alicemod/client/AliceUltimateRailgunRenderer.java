package net.teramods.alicemod.client;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.teramods.alicemod.entity.AliceUltimateRailgunEntity;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public final class AliceUltimateRailgunRenderer extends GeoEntityRenderer<AliceUltimateRailgunEntity> {
    public AliceUltimateRailgunRenderer(EntityRendererProvider.Context context) {
        super(context, new AliceUltimateRailgunModel());
        this.shadowRadius = 0.0F;
        // Original model coordinates span roughly 14.6 units along the barrel axis;
        // 0.68 scaling yields an in-world weapon length close to the requested 10 blocks.
        this.scaleWidth = 0.68F;
        this.scaleHeight = 0.68F;
    }
}
