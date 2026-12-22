package net.teramods.alicemod.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** High-energy prismatic impact, shock-ring and crystal-shard particles. */
public final class AliceCombatParticles {
    private AliceCombatParticles() {}

    public static final class Provider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;
        private final Kind kind;
        public Provider(SpriteSet sprites, Kind kind) { this.sprites = sprites; this.kind = kind; }
        @Override public Particle createParticle(SimpleParticleType type, ClientLevel level, double x, double y, double z,
                                                 double xs, double ys, double zs) {
            return new CombatParticle(level, x, y, z, xs, ys, zs, sprites, kind);
        }
    }

    public enum Kind { FLARE, RING, SHARD }

    private static final class CombatParticle extends TextureSheetParticle {
        private final SpriteSet sprites;
        private final Kind kind;
        private final float baseScale;
        private final float rotationSpeed;
        private final float seed;

        private static float clamp(float value, float min, float max) { return Math.max(min, Math.min(max, value)); }

        private CombatParticle(ClientLevel level, double x, double y, double z, double xs, double ys, double zs,
                               SpriteSet sprites, Kind kind) {
            super(level, x, y, z, 0, 0, 0);
            this.sprites = sprites;
            this.kind = kind;
            this.seed = random.nextFloat() * 6.2831855f;
            this.gravity = 0.0f;
            this.hasPhysics = false;
            this.friction = 0.88f;
            this.alpha = 1.0f;
            this.setSpriteFromAge(sprites);
            switch (kind) {
                case FLARE -> {
                    this.lifetime = 9 + random.nextInt(5);
                    this.baseScale = clamp((float) Math.abs(xs), 0.42f, 2.4f) * (0.88f + random.nextFloat() * .28f);
                    this.quadSize = baseScale;
                    this.roll = (float) ys;
                    this.rCol = 0.70f; this.gCol = 0.96f; this.bCol = 1.0f;
                    this.xd = (random.nextDouble() - .5) * .035;
                    this.yd = (random.nextDouble() - .5) * .035;
                    this.zd = (random.nextDouble() - .5) * .035;
                    this.rotationSpeed = 0.18f + random.nextFloat() * .12f;
                }
                case RING -> {
                    this.lifetime = 15 + random.nextInt(7);
                    this.baseScale = clamp((float) Math.abs(xs), 0.30f, 2.6f);
                    this.quadSize = baseScale * .55f;
                    this.rCol = 0.28f; this.gCol = 0.91f; this.bCol = 1.0f;
                    this.rotationSpeed = (random.nextBoolean() ? 1 : -1) * (0.035f + random.nextFloat() * .025f);
                    this.roll = (float) ys;
                }
                default -> {
                    this.lifetime = 11 + random.nextInt(8);
                    this.baseScale = clamp((float) Math.abs(xs), 0.12f, 0.72f);
                    this.quadSize = baseScale;
                    this.roll = (float) ys;
                    this.rCol = 0.42f; this.gCol = 0.91f; this.bCol = 1.0f;
                    double spread = clamp((float) Math.abs(zs), .015f, .8f);
                    this.xd = (random.nextDouble() - .5) * spread * 2.0;
                    this.yd = (random.nextDouble() - .5) * spread * 2.0 + .025;
                    this.zd = (random.nextDouble() - .5) * spread * 2.0;
                    this.rotationSpeed = (random.nextBoolean() ? 1 : -1) * (.13f + random.nextFloat() * .16f);
                    this.rCol = .30f + random.nextFloat() * .12f;
                    this.gCol = .82f + random.nextFloat() * .14f;
                    this.bCol = 1.0f;
                }
            }
        }

        @Override public void tick() {
            xo = x; yo = y; zo = z;
            if (age++ >= lifetime) { remove(); return; }
            float progress = (float) age / (float) lifetime;
            float fade = (float) Math.pow(Math.max(0.0f, 1.0f - progress), kind == Kind.RING ? .78 : 1.35);
            alpha = kind == Kind.FLARE ? Math.min(1.0f, fade * 1.45f) : fade;
            switch (kind) {
                case FLARE -> {
                    float pulse = 1.0f + .12f * (float) Math.sin(age * .9f + seed);
                    quadSize = baseScale * (0.56f + .72f * progress) * pulse;
                    roll += rotationSpeed;
                    xd *= .72; yd *= .72; zd *= .72;
                }
                case RING -> {
                    quadSize = baseScale * (.55f + progress * 1.55f);
                    roll += rotationSpeed;
                }
                case SHARD -> {
                    quadSize = baseScale * (1.0f - .28f * progress);
                    roll += rotationSpeed;
                    xd *= .94; yd = yd * .94 - .001; zd *= .94;
                    x += xd; y += yd; z += zd;
                }
            }
            setSpriteFromAge(sprites);
        }

        @Override public int getLightColor(float partialTick) { return 0xF000F0; }
        @Override public ParticleRenderType getRenderType() { return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT; }
    }
}
