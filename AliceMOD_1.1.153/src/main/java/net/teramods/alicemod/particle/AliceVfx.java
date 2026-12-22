package net.teramods.alicemod.particle;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.teramods.alicemod.AliceMOD;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import net.teramods.alicemod.network.AliceVfxPacket;
import net.teramods.alicemod.network.NetworkHandler;

/** Server-synchronized cues for the custom mesh VFX engine, with particle fallback. */
public final class AliceVfx {
    private static volatile boolean particleFailureLogged;
    public static final int ORB = 0;
    public static final int RING = 1;
    public static final int SLASH = 2;
    public static final int SHOCKWAVE = 3;
    public static final int SPIRAL = 4;
    public static final int SHIELD = 5;
    public static final int BEAM = 6;
    public static final int PILLAR = 7;
    public static final int IMPACT = 8;
    public static final int SHARDS = 9;

    private AliceVfx() {}

    private static void send(ServerLevel level, int type, Vec3 start, Vec3 end, Vec3 audienceCenter,
                             float size, float rotation) {
        if (level == null || start == null) return;
        Vec3 finish = end == null ? start : end;
        Vec3 center = audienceCenter == null ? start : audienceCenter;
        AliceVfxPacket packet = new AliceVfxPacket(type,
                start.x, start.y, start.z, finish.x, finish.y, finish.z,
                clamp(size, .12f, 36.0f), rotation, level.getRandom().nextInt());
        NetworkHandler.sendVfx(level, center, 112.0D, packet);
    }

    private static void send(ServerLevel level, int type, Vec3 start, Vec3 end, float size, float rotation) {
        send(level, type, start, end, start, size, rotation);
    }

    public static void flare(ServerLevel level, Vec3 position, float size, float rotation) {
        send(level, ORB, position, position, size, rotation);
        // Low-cost fallback remains visible when custom render events or shader support are unavailable.
        safeSendParticles(level, AliceParticleTypes.PRISMATIC_FLARE.get(), position.x, position.y, position.z,
                0, clamp(size, .42f, 2.4f), rotation, 0.0, 0.0);
    }

    public static void ring(ServerLevel level, Vec3 position, float size, float rotation) {
        send(level, RING, position, position, size, rotation);
        safeSendParticles(level, AliceParticleTypes.ENERGY_RING.get(), position.x, position.y, position.z,
                0, clamp(size, .30f, 2.6f), rotation, 0.0, 0.0);
    }

    public static void slash(ServerLevel level, Vec3 position, float yawDegrees, float size) {
        send(level, SLASH, position, position, size, yawDegrees);
        // Particle-only fallback: a curved, vertical crescent made from a few emissive sparks.
        double yaw = Math.toRadians(yawDegrees);
        Vec3 right = new Vec3(Math.cos(yaw), 0.0, -Math.sin(yaw));
        for (int i = 0; i <= 8; i++) {
            double a = -1.12 + 2.24 * i / 8.0;
            Vec3 p = position.add(right.scale(Math.cos(a) * size)).add(0.0, Math.sin(a) * size, 0.0);
            safeSendParticles(level, (i & 1) == 0 ? AliceParticleTypes.BLUE_ARC.get() : AliceParticleTypes.VIOLET_ARC.get(),
                    p.x, p.y, p.z, 1, .025, .025, .025, .018);
        }
    }

    public static void shockwave(ServerLevel level, Vec3 position, float size) {
        send(level, SHOCKWAVE, position, position, size, 0.0f);
        safeSendParticles(level, AliceParticleTypes.ENERGY_RING.get(), position.x, position.y + .035, position.z,
                0, clamp(size * 1.15f, .30f, 2.6f), 0.0, 0.0, 0.0);
        safeSendParticles(level, AliceParticleTypes.CYAN_SHARD.get(), position.x, position.y + .05, position.z,
                12, size * .55, .045, size * .55, .035);
    }

    public static void spiral(ServerLevel level, Vec3 position, float size, float rotation) {
        send(level, SPIRAL, position, position, size, rotation);
        // A sparse helix is retained for shader-disabled / mesh-quality-zero clients.
        for (int i = 0; i < 14; i++) {
            double t = i / 13.0;
            double a = rotation + t * Math.PI * 4.2;
            double radius = size * (.20 + .22 * t);
            Vec3 p = position.add(Math.cos(a) * radius, (t - .5) * size * 1.5, Math.sin(a) * radius);
            safeSendParticles(level, (i & 1) == 0 ? AliceParticleTypes.BLUE_ARC.get() : AliceParticleTypes.VIOLET_ARC.get(),
                    p.x, p.y, p.z, 1, .02, .02, .02, .01);
        }
    }

    public static void shield(ServerLevel level, Vec3 position, float yawDegrees, float size) {
        send(level, SHIELD, position, position, size, yawDegrees);
        double yaw = Math.toRadians(yawDegrees);
        Vec3 right = new Vec3(Math.cos(yaw), 0.0, -Math.sin(yaw));
        Vec3 forward = new Vec3(Math.sin(yaw), 0.0, Math.cos(yaw));
        Vec3 origin = position.add(forward.scale(.30 * size));
        for (int i = 0; i <= 10; i++) {
            double a = -Math.PI * .48 + Math.PI * .96 * i / 10.0;
            Vec3 p = origin.add(right.scale(Math.sin(a) * size)).add(0.0, Math.cos(a) * size * .76, 0.0);
            safeSendParticles(level, AliceParticleTypes.BLUE_ARC.get(), p.x, p.y, p.z, 1, .02, .02, .02, .008);
        }
    }

    public static void beam(ServerLevel level, Vec3 start, Vec3 end, float width) {
        Vec3 audienceCenter = start.add(end).scale(.5);
        // Center the recipient radius on the beam midpoint so players near either end
        // can receive long EX beams without increasing packet fan-out excessively.
        send(level, BEAM, start, end, audienceCenter, width, 0.0f);
        Vec3 delta = end.subtract(start);
        double length = delta.length();
        int steps = Math.max(2, Math.min(28, (int)Math.ceil(length / 7.5)));
        Vec3 direction = length > .001 ? delta.scale(1.0 / length) : new Vec3(0, 0, 1);
        Vec3 side = direction.cross(Math.abs(direction.y) < .9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).normalize();
        for (int i = 0; i <= steps; i++) {
            double t = (double)i / steps;
            Vec3 p = start.lerp(end, t).add(side.scale((level.getRandom().nextDouble() - .5) * width * .8));
            safeSendParticles(level, (i & 1) == 0 ? AliceParticleTypes.BLUE_ARC.get() : AliceParticleTypes.VIOLET_ARC.get(),
                    p.x, p.y, p.z, 1, .02, .02, .02, .01);
        }
    }

    public static void pillar(ServerLevel level, Vec3 position, float height, float rotation) {
        send(level, PILLAR, position, position, height, rotation);
        for (int strand = 0; strand < 2; strand++) {
            for (int i = 0; i < 6; i++) {
                double t = i / 5.0;
                double a = rotation + t * Math.PI * 4.0 + strand * Math.PI;
                double radius = height * .22;
                Vec3 p = position.add(Math.cos(a) * radius, t * height, Math.sin(a) * radius);
                safeSendParticles(level, strand == 0 ? AliceParticleTypes.BLUE_ARC.get() : AliceParticleTypes.VIOLET_ARC.get(),
                        p.x, p.y, p.z, 1, .025, .025, .025, .012);
            }
        }
    }

    public static void impact(ServerLevel level, Vec3 position, float size) {
        send(level, IMPACT, position, position, size, 0.0f);
        // Compact fallback silhouette: one hot core, one expanding ring, and a small crystal burst.
        safeSendParticles(level, AliceParticleTypes.PRISMATIC_FLARE.get(), position.x, position.y, position.z,
                0, clamp(size * .62f, .42f, 2.4f), 0.0, 0.0, 0.0);
        safeSendParticles(level, AliceParticleTypes.ENERGY_RING.get(), position.x, position.y + .035, position.z,
                0, clamp(size * 1.15f, .30f, 2.6f), 0.0, 0.0, 0.0);
        safeSendParticles(level, AliceParticleTypes.CYAN_SHARD.get(), position.x, position.y + .05, position.z,
                14, size * .42, .09, size * .42, .06);
    }

    public static void shards(ServerLevel level, Vec3 position, int count, float size, float spread) {
        int safeCount = Math.max(0, Math.min(48, count));
        float safeSize = clamp(size, .12f, .72f);
        float safeSpread = clamp(spread, .015f, .8f);
        send(level, SHARDS, position, position, Math.max(safeSize * 2.4f, safeSpread * 2.2f),
                level.getRandom().nextFloat() * (float)(Math.PI * 2.0));
        // The 3D mesh burst carries the silhouette; a handful of registered particles
        // preserve the low-quality fallback without emitting dozens of network packets.
        int fallbackCount = Math.min(6, safeCount);
        for (int i = 0; i < fallbackCount; i++) {
            double ox = (level.getRandom().nextDouble() - .5) * safeSpread * .30;
            double oy = (level.getRandom().nextDouble() - .5) * safeSpread * .30;
            double oz = (level.getRandom().nextDouble() - .5) * safeSpread * .30;
            float rotation = level.getRandom().nextFloat() * (float)(Math.PI * 2.0);
            safeSendParticles(level, AliceParticleTypes.CYAN_SHARD.get(), position.x + ox, position.y + oy, position.z + oz,
                    0, safeSize, rotation, safeSpread, 0.0);
        }
    }

    /**
     * Plays a resource-pack-defined composition. networkId is the definition's unique JSON
     * network_id (10..255); the packet still contains only one byte id plus position/scale data.
     */
    public static void custom(ServerLevel level, int networkId, Vec3 start, Vec3 end,
                              float size, float rotation) {
        if (level == null || networkId < 10 || networkId > 255 || start == null) return;
        Vec3 finish = end == null ? start : end;
        Vec3 center = start.add(finish).scale(0.5D);
        double reach = Math.max(112.0D, Math.min(256.0D, start.distanceTo(finish) * 0.5D + 80.0D));
        AliceVfxPacket packet = new AliceVfxPacket(networkId,
                start.x, start.y, start.z, finish.x, finish.y, finish.z,
                clamp(size, .12f, 36.0f), Float.isFinite(rotation) ? rotation : 0.0F,
                level.getRandom().nextInt());
        NetworkHandler.sendVfx(level, center, reach, packet);
    }

    public static void localFlare(Level level, Vec3 position, float size) {
        if (level.isClientSide) safeLocalParticle(level, AliceParticleTypes.PRISMATIC_FLARE.get(),
                position.x, position.y, position.z, size, 0.0, 0.0);
    }

    public static void localShard(Level level, Vec3 position, float size, float spread) {
        if (level.isClientSide) safeLocalParticle(level, AliceParticleTypes.CYAN_SHARD.get(),
                position.x, position.y, position.z, size, 0.0, spread);
    }

    private static void safeSendParticles(ServerLevel level, ParticleOptions particle,
                                          double x, double y, double z, int count,
                                          double dx, double dy, double dz, double speed) {
        try {
            level.sendParticles(particle, x, y, z, count, dx, dy, dz, speed);
        } catch (RuntimeException | LinkageError failure) {
            if (!particleFailureLogged) {
                particleFailureLogged = true;
                AliceMOD.LOGGER.warn("AliceMOD particle fallback failed; custom gameplay will continue", failure);
            }
        }
    }

    private static void safeLocalParticle(Level level, ParticleOptions particle,
                                          double x, double y, double z, double dx, double dy, double dz) {
        try { level.addParticle(particle, x, y, z, dx, dy, dz); }
        catch (RuntimeException | LinkageError failure) {
            if (!particleFailureLogged) {
                particleFailureLogged = true;
                AliceMOD.LOGGER.warn("AliceMOD local particle fallback failed", failure);
            }
        }
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
