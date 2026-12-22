package net.teramods.alicemod.client.vfx;

import java.util.ArrayList;
import java.util.List;

/** Data-only definition; all values are validated and clamped by VfxDefinitionManager. */
public final class VfxDefinition {
    public String id = "";
    public int network_id = -1;
    public int duration_ticks = 24;
    public String preset = "energy";
    public List<Layer> layers = new ArrayList<>();

    public static final class Layer {
        public String shader = "universal_glow";
        public String shape = "ring";
        public String preset = "";
        public String color = "#55D8FF";
        public String color_end = "#FFFFFF";
        public float start_tick = 0.0F;
        public float duration_ticks = -1.0F;
        public float opacity = 0.82F;
        public float opacity_end = 0.0F;
        public float intensity = 1.5F;
        public float scale = 1.0F;
        public float scale_end = 1.15F;
        public float rotation = 0.0F;
        public float rotation_speed = 0.0F;
        public float animation_speed = 1.0F;
        public float noise_strength = 0.12F;
        public float move_x = 0.0F;
        public float move_y = 0.0F;
        public float move_z = 0.0F;
        public String easing = "ease_out";
        public List<Layer> children = new ArrayList<>();
    }

    public static final class Preset {
        public String id = "";
        public String primary = "#55D8FF";
        public String secondary = "#8C69FF";
        public String accent = "#FFFFFF";
        public List<String> modules = new ArrayList<>();
    }
}
