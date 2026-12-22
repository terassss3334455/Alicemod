package net.teramods.alicemod.client;

import net.teramods.alicemod.item.DigitalSeveranceBladeItem;
import software.bernie.geckolib.renderer.GeoItemRenderer;
import software.bernie.geckolib.renderer.layer.AutoGlowingGeoLayer;

/** Renders the sculpted sword body and its independent emissive mask. */
public final class DigitalSeveranceBladeRenderer extends GeoItemRenderer<DigitalSeveranceBladeItem> {
    public DigitalSeveranceBladeRenderer() {
        super(new DigitalSeveranceBladeModel());
        addRenderLayer(new AutoGlowingGeoLayer<>(this));
    }
}
