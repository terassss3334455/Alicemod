package net.teramods.alicemod.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;

public class AliceGlowParticle extends TextureSheetParticle {
    private final SpriteSet sprites;
    protected AliceGlowParticle(ClientLevel level, double x, double y, double z, double xs, double ys, double zs, SpriteSet sprites, float red, float green, float blue) {
        super(level, x, y, z, xs, ys, zs);
        this.sprites = sprites;
        this.rCol = red; this.gCol = green; this.bCol = blue;
        // Larger, hotter cores make Alice's custom particles read as luminous energy,
        // while the soft radial sprite keeps the silhouette clean instead of blocky.
        this.quadSize = 0.12f + random.nextFloat() * 0.085f;
        this.lifetime = 16 + random.nextInt(11);
        this.gravity = -0.015f;
        this.hasPhysics = false;
        this.xd = xs * 0.36; this.yd = ys * 0.34 + 0.018; this.zd = zs * 0.36;
        this.alpha = 0.98f;
        setSpriteFromAge(sprites);
    }
    @Override public void tick() {
        super.tick();
        if (!removed) {
            setSpriteFromAge(sprites);
            float progress = (float) age / (float) lifetime;
            // Hold peak luminance for the first part of the particle, then fade smoothly.
            this.alpha = progress < 0.22f ? 0.98f : (float) Math.pow(1.0f - progress, 1.35);
            float pulse = 1.0f + 0.035f * (float) Math.sin(age * 0.9f);
            this.quadSize = (0.205f * (0.82f + 0.18f * (1.0f - progress))) * pulse;
        }
    }
    @Override public ParticleRenderType getRenderType() { return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT; }
    public static class BlueProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites; public BlueProvider(SpriteSet s) { sprites = s; }
        @Override public Particle createParticle(SimpleParticleType t, ClientLevel l, double x, double y, double z, double xs, double ys, double zs) { return new AliceGlowParticle(l,x,y,z,xs,ys,zs,sprites,.30f,.90f,1.0f); }
    }
    public static class VioletProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites; public VioletProvider(SpriteSet s) { sprites = s; }
        @Override public Particle createParticle(SimpleParticleType t, ClientLevel l, double x, double y, double z, double xs, double ys, double zs) { return new AliceGlowParticle(l,x,y,z,xs,ys,zs,sprites,.78f,.46f,1.0f); }
    }
    public static class OrangeProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites; public OrangeProvider(SpriteSet s) { sprites = s; }
        @Override public Particle createParticle(SimpleParticleType t, ClientLevel l, double x, double y, double z, double xs, double ys, double zs) { return new AliceGlowParticle(l,x,y,z,xs,ys,zs,sprites,1.0f,.62f,.18f); }
    }
}
