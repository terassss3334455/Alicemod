package net.teramods.alicemod.client;

import net.teramods.alicemod.item.HikariItem;
import software.bernie.geckolib.renderer.GeoItemRenderer;

public class HikariRenderer extends GeoItemRenderer<HikariItem> {
    public HikariRenderer() { super(new HikariModel()); }
}
