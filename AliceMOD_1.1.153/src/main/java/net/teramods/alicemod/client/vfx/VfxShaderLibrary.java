package net.teramods.alicemod.client.vfx;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.teramods.alicemod.AliceMOD;

import java.io.IOException;

/** One cached universal material shader; modules are uniform-selected, not recompiled per effect. */
public final class VfxShaderLibrary {
    public enum Module {
        UNIVERSAL_GLOW, BLOOM, ENERGY_FLOW, NOISE, DISTORTION, REFRACTION, DISSOLVE,
        FRESNEL, GRADIENT, MASK, SCAN, UV_ANIMATION, EMISSIVE, SHOCKWAVE;

        public static Module fromName(String name) {
            if (name == null) return UNIVERSAL_GLOW;
            return switch (name.toLowerCase(java.util.Locale.ROOT)) {
                case "universal_glow", "glow" -> UNIVERSAL_GLOW;
                case "bloom" -> BLOOM;
                case "energy_flow", "flow" -> ENERGY_FLOW;
                case "noise" -> NOISE;
                case "distortion" -> DISTORTION;
                case "refraction" -> REFRACTION;
                case "dissolve" -> DISSOLVE;
                case "fresnel" -> FRESNEL;
                case "gradient" -> GRADIENT;
                case "mask" -> MASK;
                case "scan" -> SCAN;
                case "uv_animation", "uv" -> UV_ANIMATION;
                case "emissive" -> EMISSIVE;
                case "shockwave" -> SHOCKWAVE;
                default -> UNIVERSAL_GLOW;
            };
        }
    }

    private static volatile ShaderInstance universal;
    private static volatile boolean failed;
    private VfxShaderLibrary() {}

    public static void register(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    new ResourceLocation(AliceMOD.MODID, "universal_vfx"),
                    DefaultVertexFormat.POSITION_COLOR),
                    shader -> universal = shader);
            failed = false;
        } catch (IOException | RuntimeException | LinkageError failure) {
            universal = null;
            if (!failed) AliceMOD.LOGGER.error("AliceMOD universal VFX shader unavailable; using position-color fallback", failure);
            failed = true;
        }
    }

    public static ShaderInstance get() { return universal; }

    public static void configure(Module module, float gameTime, float noise, float flow, float intensity) {
        ShaderInstance shader = universal;
        if (shader == null) return;
        try {
            var uniform = shader.getUniform("GameTime");
            if (uniform != null) uniform.set(gameTime);
            uniform = shader.getUniform("VfxModule");
            if (uniform != null) uniform.set(module.ordinal());
            uniform = shader.getUniform("VfxNoise");
            if (uniform != null) uniform.set(noise);
            uniform = shader.getUniform("VfxFlow");
            if (uniform != null) uniform.set(flow);
            uniform = shader.getUniform("VfxIntensity");
            if (uniform != null) uniform.set(intensity);
        } catch (RuntimeException | LinkageError failure) {
            if (!failed) AliceMOD.LOGGER.warn("AliceMOD VFX shader uniform update failed; fallback rendering is active", failure);
            failed = true;
            universal = null;
        }
    }
}
