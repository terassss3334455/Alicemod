package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.BinahEntity;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.List;

/**
 * Binah's bespoke world-space VFX. All effects are closed triangle/quad meshes rendered by
 * the normal world renderer; this class deliberately never creates Minecraft Particle objects.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class BinahVfxRenderer {
    private static final ResourceLocation BEAM_TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/binah_beam.png");
    private static final ResourceLocation CORONA_TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/binah_beam_corona.png");
    private static final RenderType BEAM_TYPE = RenderType.entityTranslucent(BEAM_TEXTURE);
    private static final RenderType CORONA_TYPE = RenderType.entityTranslucent(CORONA_TEXTURE);
    private static final ResourceLocation SUPER_PLASMA_TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/binah_annihilation_plasma.png");
    private static final ResourceLocation SUPER_CORONA_TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/binah_annihilation_corona.png");
    private static final RenderType SUPER_PLASMA_TYPE = RenderType.entityTranslucent(SUPER_PLASMA_TEXTURE);
    private static final RenderType SUPER_CORONA_TYPE = RenderType.entityTranslucent(SUPER_CORONA_TEXTURE);

    private BinahVfxRenderer() {}

    @SubscribeEvent
    public static void renderWorldEffects(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) return;

        Vec3 camera = event.getCamera().getPosition();
        AABB search = minecraft.player.getBoundingBox().inflate(224.0D, 128.0D, 224.0D);
        List<BinahEntity> bosses = minecraft.level.getEntitiesOfClass(BinahEntity.class, search,
                boss -> boss.isAlive() && boss.distanceToSqr(minecraft.player) < 224.0D * 224.0D);
        if (bosses.isEmpty()) return;

        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        VertexConsumer beam = buffers.getBuffer(BEAM_TYPE);
        VertexConsumer corona = buffers.getBuffer(CORONA_TYPE);
        VertexConsumer superBeam = buffers.getBuffer(SUPER_PLASMA_TYPE);
        VertexConsumer superCorona = buffers.getBuffer(SUPER_CORONA_TYPE);
        PoseStack poseStack = event.getPoseStack();
        float partial = event.getPartialTick();

        for (BinahEntity boss : bosses) {
            poseStack.pushPose();
            poseStack.translate(boss.getX() - camera.x, boss.getY() - camera.y, boss.getZ() - camera.z);
            renderBossEffects(poseStack, beam, corona, superBeam, superCorona, boss, partial);
            poseStack.popPose();
        }

        buffers.endBatch(BEAM_TYPE);
        buffers.endBatch(CORONA_TYPE);
        buffers.endBatch(SUPER_PLASMA_TYPE);
        buffers.endBatch(SUPER_CORONA_TYPE);
    }

    private static void renderBossEffects(PoseStack poseStack, VertexConsumer beam, VertexConsumer corona,
                                          VertexConsumer superBeam, VertexConsumer superCorona,
                                          BinahEntity boss, float partial) {
        int action = boss.getAction();
        int ticks = boss.getActionTicks();
        Vec3 headWorld = boss.getHeadPositionForRender();
        Vec3 head = headWorld.subtract(boss.position());
        float time = boss.tickCount + partial;

        switch (action) {
            case BinahEntity.ACTION_EMERGE -> renderEmergence(poseStack, beam, corona, boss, head, time, false);
            case BinahEntity.ACTION_BURROW -> renderEmergence(poseStack, beam, corona, boss, head, time, true);
            case BinahEntity.ACTION_ROAR -> renderRoar(poseStack, beam, corona, head, ticks, time);
            case BinahEntity.ACTION_LASER_CHARGE -> renderLaserTelegraph(poseStack, beam, corona, boss, partial, time);
            case BinahEntity.ACTION_LASER_FIRE -> renderLaserBeam(poseStack, beam, corona, boss, partial, ticks, time);
            case BinahEntity.ACTION_SUPER_BEAM_CHARGE -> renderSuperBeamCharge(poseStack, beam, corona, boss, partial, ticks, time);
            case BinahEntity.ACTION_SUPER_BEAM -> renderSuperBeam(poseStack, superBeam, superCorona, boss, partial, ticks, time);
            case BinahEntity.ACTION_MISSILE_LOCK -> renderMissileLock(poseStack, beam, corona, boss, ticks, time);
            case BinahEntity.ACTION_MISSILE_TRAVEL -> renderMissiles(poseStack, beam, corona, boss, partial, ticks, time);
            case BinahEntity.ACTION_SANDSTORM -> renderSandstorm(poseStack, beam, corona, boss, ticks, time);
            case BinahEntity.ACTION_STUN -> renderStun(poseStack, beam, corona, head, ticks, time);
            default -> {
                // Low-intensity gold mechanical wake around the exposed crown while idle.
                if (boss.isExposed() && time % 48.0F < 28.0F) {
                    float pulse = 0.5F + 0.5F * (float)Math.sin(time * 0.055F);
                    renderRing(poseStack, corona, head.add(0, 1.35D, 0), 1.5D + pulse * 0.5D,
                            0.075D, new Tint(1.0F, 0.64F, 0.18F, 0.20F + pulse * 0.16F), time * 0.012F);
                }
            }
        }
    }

    private static void renderEmergence(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                        BinahEntity boss, Vec3 head, float time, boolean burrowing) {
        float ticks = boss.getActionTicks();
        float p = clamp(ticks / (burrowing ? 52.0F : 132.0F));
        float strength = burrowing ? (1.0F - p) : p;
        double radius = 4.0D + (burrowing ? p : (1.0F - p)) * 24.0D;
        Vec3 ground = new Vec3(0.0D, 0.08D, 0.0D);
        for (int layer = 0; layer < 4; layer++) {
            double r = radius + layer * 2.25D;
            renderRing(ps, corona, ground, r, 0.14D - layer * 0.018D,
                    new Tint(1.0F, 0.48F + layer * 0.08F, 0.08F, strength * (0.62F - layer * 0.11F)), time * (0.018F + layer * 0.006F));
        }
        // Forty-eight raised shard-like struts make the ground split look like one continuous eruption,
        // rather than a cloud of particles.
        for (int i = 0; i < 24; i++) {
            double angle = (Math.PI * 2.0D * i / 24.0D) + time * (burrowing ? -0.012D : 0.012D);
            double r = radius * (0.72D + 0.12D * Math.sin(i * 1.9D));
            Vec3 base = new Vec3(Math.cos(angle) * r, 0.10D, Math.sin(angle) * r);
            Vec3 tip = base.add(Math.cos(angle) * (0.8D + strength * 1.8D), 1.0D + strength * (2.0D + (i % 4)), Math.sin(angle) * (0.8D + strength * 1.8D));
            renderTube(ps, beam, base, tip, 0.10D + strength * 0.045D,
                    new Tint(1.0F, 0.56F, 0.12F, strength * 0.72F), 0.0F);
        }
        renderRing(ps, beam, head.add(0.0D, -1.4D, 0.0D), 2.8D + strength * 2.0D, 0.07D,
                new Tint(1.0F, 0.72F, 0.22F, strength * 0.72F), time * 0.02F);
    }

    private static void renderLaserTelegraph(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                             BinahEntity boss, float partial, float time) {
        Vec3 originWorld = boss.getBeamOriginForRender();
        Vec3 direction = boss.getBeamDirectionForRender();
        Vec3 endWorld = clipBeam(boss, originWorld, direction, BinahEntity.LASER_RANGE);
        Vec3 origin = originWorld.subtract(boss.position());
        Vec3 end = endWorld.subtract(boss.position());
        float pulse = 0.55F + 0.45F * (float)Math.sin(time * 0.42F);
        renderTube(ps, corona, origin, end, 0.38D + pulse * 0.10D,
                new Tint(1.0F, 0.50F, 0.08F, 0.16F + pulse * 0.14F), 0.0F);
        renderTube(ps, beam, origin, end, 0.055D + pulse * 0.018D,
                new Tint(1.0F, 0.87F, 0.48F, 0.78F), 0.0F);
        renderSpiral(ps, corona, origin, end, 0.58D, 2.0D, 0.045D,
                new Tint(1.0F, 0.70F, 0.18F, 0.66F), time * 0.17F);
        renderMuzzleRings(ps, beam, origin, direction, time, pulse);
    }

    private static void renderLaserBeam(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                        BinahEntity boss, float partial, int ticks, float time) {
        Vec3 originWorld = boss.getBeamOriginForRender();
        Vec3 direction = boss.getBeamDirectionForRender();
        Vec3 endWorld = clipBeam(boss, originWorld, direction, BinahEntity.LASER_RANGE);
        Vec3 origin = originWorld.subtract(boss.position());
        Vec3 end = endWorld.subtract(boss.position());
        double distance = origin.distanceTo(end);
        float fade = Math.min(1.0F, Math.min((ticks + partial) / 2.0F, (28.0F - ticks - partial) / 4.0F));
        fade = clamp(fade);
        float pulse = 0.94F + 0.06F * (float)Math.sin(time * 0.9F);
        // The main beam is a volumetric multi-shell cylinder, not a line of particles.
        renderTube(ps, corona, origin, end, 1.35D,
                new Tint(1.0F, 0.35F, 0.045F, fade * 0.36F), time * 0.02F);
        renderTube(ps, corona, origin, end, 0.82D,
                new Tint(1.0F, 0.63F, 0.12F, fade * 0.52F), time * 0.035F);
        renderTube(ps, beam, origin, end, 0.39D,
                new Tint(1.0F, 0.82F, 0.36F, fade * pulse), time * 0.06F);
        renderTube(ps, beam, origin, end, 0.16D,
                new Tint(1.0F, 0.98F, 0.84F, fade), time * 0.08F);
        renderSpiral(ps, corona, origin, end, 0.72D, 3.4D, 0.075D,
                new Tint(1.0F, 0.78F, 0.30F, fade * 0.88F), time * 0.22F);
        renderSpiral(ps, beam, origin, end, 0.34D, 2.2D, 0.045D,
                new Tint(1.0F, 0.98F, 0.80F, fade), -time * 0.31F);
        // Expanding ring at the wall/terrain termination point.
        if (distance > 1.0D) {
            Vec3 endRing = end.subtract(direction.scale(0.06D));
            renderRingFacing(ps, corona, endRing, direction, 1.0D + (ticks % 5) * 0.17D,
                    0.12D, new Tint(1.0F, 0.68F, 0.18F, fade * 0.72F), time * 0.12F);
        }
    }

    /**
     * Charge phase: the mouth aperture becomes a three-dimensional containment cage.
     * Energy is pulled inward along curved sheets, rather than forming a generic glowing orb.
     */
    private static void renderSuperBeamCharge(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                              BinahEntity boss, float partial, int ticks, float time) {
        Vec3 origin = boss.getBeamOriginForRender().subtract(boss.position());
        Vec3 direction = boss.getBeamDirectionForRender().normalize();
        Vec3 side = perpendicular(direction);
        Vec3 up = direction.cross(side).normalize();
        float progress = clamp((ticks + partial) / (float) BinahEntity.SUPER_BEAM_CHARGE_TICKS);
        double aperture = 2.2D + progress * 4.2D;
        double compression = 1.0D - progress * 0.72D;

        // Three broken, counter-rotating aperture rails frame the mouth and visibly tighten.
        renderRingFacing(ps, corona, origin, direction, aperture * 1.12D, 0.16D,
                new Tint(1.0F, 0.22F, 0.018F, 0.28F + progress * 0.24F), time * 0.06D);
        renderRingFacing(ps, beam, origin, direction, aperture * 0.84D, 0.075D,
                new Tint(1.0F, 0.88F, 0.55F, 0.72F + progress * 0.18F), -time * 0.09D);
        renderRingFacing(ps, corona, origin, direction, aperture * 0.56D, 0.11D,
                new Tint(1.0F, 0.48F, 0.06F, 0.46F), time * 0.13D);

        // Curved sheets fold into one another, showing the surrounding air being compressed.
        for (int sheet = 0; sheet < 12; sheet++) {
            double a = Math.PI * 2.0D * sheet / 12.0D + time * (sheet % 2 == 0 ? 0.018D : -0.021D);
            Vec3 outer = origin.add(side.scale(Math.cos(a) * aperture * 1.25D))
                    .add(up.scale(Math.sin(a) * aperture * 1.25D));
            Vec3 inner = origin.add(direction.scale(1.6D + progress * 1.3D))
                    .add(side.scale(Math.cos(a + 0.36D) * aperture * compression * 0.32D))
                    .add(up.scale(Math.sin(a + 0.36D) * aperture * compression * 0.32D));
            renderFoldedEnergySheet(ps, sheet % 3 == 0 ? beam : corona, outer, inner,
                    direction, time, a, 0.035D + progress * 0.045D,
                    new Tint(1.0F, 0.48F + (sheet % 3) * 0.16F, 0.04F, 0.54F + progress * 0.25F));
        }

        // A short, irregular plasma plume is drawn directly from the mouth and grows with charge.
        Vec3 shortEnd = origin.add(direction.scale(4.0D + progress * 12.0D));
        renderAnnihilationStream(ps, corona, origin, shortEnd, 1.0D + progress * 2.9D,
                time * 0.72D, 0.34F + progress * 0.20F, true);
        renderMouthCoronaFlares(ps, beam, origin, direction, side, up, aperture, time, progress);
    }

    /**
     * Ten-second annihilation discharge. Its silhouette is one turbulent, asymmetric energy body:
     * no nested tubes, no stack of glowing spheres, and no repeated generic beam texture.
     * The cross-section has a flattened/elliptical mass, migrating lobes and a breathing leading edge.
     */
    private static void renderSuperBeam(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                        BinahEntity boss, float partial, int ticks, float time) {
        Vec3 origin = boss.getBeamOriginForRender().subtract(boss.position());
        Vec3 direction = boss.getBeamDirectionForRender().normalize();
        Vec3 end = origin.add(direction.scale(BinahEntity.SUPER_BEAM_RANGE));
        float fadeIn = clamp((ticks + partial) / 5.0F);
        float fadeOut = clamp((BinahEntity.SUPER_BEAM_DURATION_TICKS - ticks - partial) / 7.0F);
        float fade = Math.min(fadeIn, fadeOut);
        Vec3 side = perpendicular(direction);
        Vec3 up = direction.cross(side).normalize();

        renderAnnihilationStream(ps, corona, origin, end, 11.2D, time * 0.84D, fade * 0.92F, false);
        // Internal hot channels are thin, ribbon-like plasma currents riding the outer surface.
        for (int strand = 0; strand < 11; strand++) {
            double phase = strand * (Math.PI * 2.0D / 11.0D) + time * (strand % 2 == 0 ? 0.12D : -0.105D);
            double radius = 4.2D + (strand % 4) * 1.25D;
            Vec3 offset = side.scale(Math.cos(phase) * radius).add(up.scale(Math.sin(phase) * radius * 0.72D));
            renderSuperFlowRibbon(ps, beam, origin.add(offset.scale(0.16D)), end.add(offset.scale(0.34D)),
                    side, up, time, phase, 0.11D + (strand % 3) * 0.035D,
                    new Tint(1.0F, 0.76F + (strand % 3) * 0.07F, 0.34F + (strand % 2) * 0.16F, fade * 0.90F));
        }

        // The muzzle is an open pressure crown with torn flame-like petals, not a spherical glow stack.
        renderMouthCoronaFlares(ps, beam, origin, direction, side, up, 5.8D, time, fade);
        // The terminal front crushes into an irregular impact plane and radial fracture sheets.
        renderAnnihilationImpact(ps, beam, corona, end, direction, side, up, time, fade);
    }

    /** Irregular plasma mass with an elliptical cross section and a moving, non-periodic lobe field. */
    private static void renderAnnihilationStream(PoseStack ps, VertexConsumer vc, Vec3 start, Vec3 end,
                                                 double maximumRadius, double time, float fade,
                                                 boolean shortCharge) {
        Vec3 axis = end.subtract(start);
        double length = axis.length();
        if (length < 0.001D || fade <= 0.001F) return;
        Vec3 direction = axis.scale(1.0D / length);
        Vec3 side = perpendicular(direction);
        Vec3 up = direction.cross(side).normalize();
        PoseStack.Pose pose = ps.last();
        int slices = shortCharge ? 54 : 132;
        int sides = shortCharge ? 28 : 42;
        for (int slice = 0; slice < slices; slice++) {
            double t0 = slice / (double)slices;
            double t1 = (slice + 1) / (double)slices;
            Vec3 c0 = annihilationCenter(start, direction, length, t0, time);
            Vec3 c1 = annihilationCenter(start, direction, length, t1, time);
            double ramp0 = smoothStep(0.0D, shortCharge ? 0.08D : 0.035D, t0);
            double ramp1 = smoothStep(0.0D, shortCharge ? 0.08D : 0.035D, t1);
            double base0 = maximumRadius * ramp0 * (0.82D + 0.13D * Math.sin(t0 * 21.0D - time * 0.15D)
                    + 0.08D * Math.sin(t0 * 47.0D + time * 0.21D));
            double base1 = maximumRadius * ramp1 * (0.82D + 0.13D * Math.sin(t1 * 21.0D - time * 0.15D)
                    + 0.08D * Math.sin(t1 * 47.0D + time * 0.21D));
            for (int j = 0; j < sides; j++) {
                double a0 = Math.PI * 2.0D * j / sides;
                double a1 = Math.PI * 2.0D * (j + 1) / sides;
                double n00 = annihilationLobe(t0, a0, time);
                double n01 = annihilationLobe(t0, a1, time);
                double n10 = annihilationLobe(t1, a0, time);
                double n11 = annihilationLobe(t1, a1, time);
                double ex = 0.78D + 0.16D * Math.sin(t0 * 8.0D + time * 0.11D);
                double ey = 0.58D + 0.12D * Math.cos(t0 * 9.0D - time * 0.09D);
                Vec3 p00 = c0.add(side.scale(Math.cos(a0) * base0 * n00 * ex))
                        .add(up.scale(Math.sin(a0) * base0 * n00 * ey));
                Vec3 p01 = c0.add(side.scale(Math.cos(a1) * base0 * n01 * ex))
                        .add(up.scale(Math.sin(a1) * base0 * n01 * ey));
                Vec3 p11 = c1.add(side.scale(Math.cos(a1) * base1 * n11 * ex))
                        .add(up.scale(Math.sin(a1) * base1 * n11 * ey));
                Vec3 p10 = c1.add(side.scale(Math.cos(a0) * base1 * n10 * ex))
                        .add(up.scale(Math.sin(a0) * base1 * n10 * ey));

                double heatWave = 0.5D + 0.5D * Math.sin(a0 * 4.0D + t0 * 61.0D - time * 0.47D
                        + Math.sin(t0 * 17.0D + time * 0.13D));
                double hotSeam = Math.pow(Math.max(0.0D, Math.sin(a0 * 9.0D - t0 * 84.0D + time * 0.62D)), 7.0D);
                float red = 1.0F;
                float green = (float)Math.min(1.0D, 0.18D + heatWave * 0.61D + hotSeam * 0.20D);
                float blue = (float)Math.min(1.0D, 0.012D + heatWave * 0.21D + hotSeam * 0.56D);
                float alpha = fade * (float)(0.62D + heatWave * 0.28D + hotSeam * 0.10D);
                Vec3 normal = side.scale(Math.cos((a0 + a1) * 0.5D) * ex)
                        .add(up.scale(Math.sin((a0 + a1) * 0.5D) * ey)).normalize();
                quad(vc, pose, p00, p01, p11, p10, new Tint(red, green, blue, alpha),
                        (float)(j / (double)sides), (float)t0,
                        (float)((j + 1) / (double)sides), (float)t0,
                        (float)((j + 1) / (double)sides), (float)t1,
                        (float)(j / (double)sides), (float)t1, normal);
            }
        }
    }

    private static Vec3 annihilationCenter(Vec3 start, Vec3 axis, double length, double t, double time) {
        double envelope = Math.sin(Math.PI * t);
        double swayA = Math.sin(t * 14.0D + time * 0.19D) * (0.16D + t * 0.45D) * envelope;
        double swayB = Math.cos(t * 19.0D - time * 0.16D) * (0.12D + t * 0.32D) * envelope;
        Vec3 helper = Math.abs(axis.y) < 0.92D ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 side = axis.cross(helper).normalize();
        Vec3 up = axis.cross(side).normalize();
        return start.add(axis.scale(length * t)).add(side.scale(swayA)).add(up.scale(swayB));
    }

    private static double annihilationLobe(double t, double angle, double time) {
        double broad = Math.sin(angle * 3.0D + t * 27.0D - time * 0.31D);
        double folded = Math.sin(angle * 7.0D - t * 59.0D + time * 0.24D);
        double sharp = Math.sin(angle * 13.0D + t * 93.0D - time * 0.17D);
        double travelling = Math.sin(t * 37.0D - time * 0.44D + Math.cos(angle * 2.0D));
        return Math.max(0.46D, Math.min(1.48D, 0.94D + broad * 0.20D + folded * 0.11D
                + sharp * 0.045D + travelling * 0.065D));
    }

    /** Flat ribbon current whose width and twist move over the plasma surface. */
    private static void renderSuperFlowRibbon(PoseStack ps, VertexConsumer vc, Vec3 start, Vec3 end,
                                              Vec3 side, Vec3 up, double time, double phase,
                                              double width, Tint tint) {
        Vec3 axis = end.subtract(start).normalize();
        PoseStack.Pose pose = ps.last();
        Vec3 previousA = null, previousB = null;
        int steps = 88;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double)steps;
            double angle = phase + t * 13.0D + time * 0.26D;
            double drift = Math.sin(t * 31.0D - time * 0.33D + phase) * 0.52D;
            Vec3 center = start.lerp(end, t)
                    .add(side.scale(Math.cos(angle) * (0.4D + t * 1.8D) + drift))
                    .add(up.scale(Math.sin(angle * 0.93D) * (0.35D + t * 1.15D)));
            Vec3 across = side.scale(Math.cos(angle + Math.PI * 0.5D))
                    .add(up.scale(Math.sin(angle + Math.PI * 0.5D))).normalize()
                    .scale(width * (0.5D + 0.5D * Math.sin(Math.PI * t)));
            Vec3 a = center.subtract(across), b = center.add(across);
            if (previousA != null) {
                Vec3 normal = b.subtract(a).cross(center.subtract(start.lerp(end, Math.max(0.0D, t - 1.0D / steps)))).normalize();
                quad(vc, pose, previousA, previousB, b, a, tint,
                        0, (float)t, 1, (float)t, 1, (float)t, 0, (float)t, normal);
            }
            previousA = a; previousB = b;
        }
    }

    private static void renderFoldedEnergySheet(PoseStack ps, VertexConsumer vc, Vec3 outer, Vec3 inner,
                                                 Vec3 direction, double time, double phase,
                                                 double width, Tint tint) {
        Vec3 bend = outer.lerp(inner, 0.5D).add(direction.scale(Math.sin(time * 0.13D + phase) * 0.6D));
        Vec3 across = perpendicular(direction).scale(width);
        PoseStack.Pose pose = ps.last();
        Vec3 a = outer.subtract(across), b = outer.add(across);
        Vec3 c = bend.add(across.scale(0.55D)), d = bend.subtract(across.scale(0.55D));
        Vec3 e = inner.add(across.scale(0.12D)), f = inner.subtract(across.scale(0.12D));
        Vec3 n = direction.cross(across).normalize();
        quad(vc, pose, a, b, c, d, tint, 0, 0, 1, 0, 1, 0.5F, 0, 0.5F, n);
        quad(vc, pose, d, c, e, f, tint, 0, 0.5F, 1, 0.5F, 1, 1, 0, 1, n);
    }

    /** Thin broken petals and inward-twisting arcs around the mouth pressure front. */
    private static void renderMouthCoronaFlares(PoseStack ps, VertexConsumer vc, Vec3 origin,
                                                Vec3 direction, Vec3 side, Vec3 up,
                                                double radius, double time, float fade) {
        PoseStack.Pose pose = ps.last();
        int petals = 18;
        for (int i = 0; i < petals; i++) {
            double a = Math.PI * 2.0D * i / petals + time * 0.009D;
            double b = a + 0.16D + 0.06D * Math.sin(time * 0.18D + i);
            double innerRadius = radius * (0.20D + 0.12D * Math.sin(time * 0.24D + i * 1.7D));
            double outerRadius = radius * (0.78D + 0.24D * Math.sin(time * 0.17D + i * 0.83D));
            Vec3 p0 = origin.add(direction.scale(0.25D)).add(side.scale(Math.cos(a) * innerRadius)).add(up.scale(Math.sin(a) * innerRadius));
            Vec3 p1 = origin.add(direction.scale(0.4D)).add(side.scale(Math.cos(b) * outerRadius)).add(up.scale(Math.sin(b) * outerRadius));
            Vec3 p2 = p1.add(direction.scale(0.45D + (i % 4) * 0.18D));
            Vec3 p3 = p0.add(direction.scale(0.85D));
            quad(vc, pose, p0, p1, p2, p3,
                    new Tint(1.0F, 0.48F + (i % 4) * 0.12F, 0.04F, fade * 0.72F),
                    0, 0, 1, 0, 1, 1, 0, 1, direction);
        }
    }

    private static void renderAnnihilationImpact(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                                 Vec3 center, Vec3 direction, Vec3 side, Vec3 up,
                                                 double time, float fade) {
        double radius = 11.8D + 1.5D * Math.sin(time * 0.23D);
        renderRingFacing(ps, corona, center, direction, radius * 1.24D, 0.24D,
                new Tint(1.0F, 0.20F, 0.012F, fade * 0.72F), time * 0.055D);
        renderRingFacing(ps, beam, center.add(direction.scale(-0.08D)), direction, radius * 0.71D, 0.11D,
                new Tint(1.0F, 0.88F, 0.58F, fade * 0.94F), -time * 0.082D);
        PoseStack.Pose pose = ps.last();
        // Fracture tongues radiate away from the impact plane; their lengths pulse independently.
        for (int i = 0; i < 36; i++) {
            double a = Math.PI * 2.0D * i / 36.0D + time * 0.014D;
            double r0 = radius * (0.44D + 0.12D * Math.sin(i * 1.91D + time * 0.2D));
            double r1 = radius * (0.86D + 0.21D * Math.sin(i * 2.37D - time * 0.17D));
            Vec3 radial = side.scale(Math.cos(a)).add(up.scale(Math.sin(a))).normalize();
            Vec3 p0 = center.add(radial.scale(r0));
            Vec3 p1 = center.add(radial.scale(r1)).add(direction.scale(Math.sin(a * 3.0D + time * 0.2D) * 0.42D));
            Vec3 p2 = p1.add(direction.scale(0.34D + (i % 5) * 0.08D));
            Vec3 p3 = p0.add(direction.scale(-0.12D));
            quad(beam, pose, p0, p1, p2, p3,
                    new Tint(1.0F, 0.64F + (i % 3) * 0.1F, 0.18F, fade * (0.30F + (i % 4) * 0.11F)),
                    0, 0, 1, 0, 1, 1, 0, 1, direction);
        }
    }

    private static double smoothStep(double edge0, double edge1, double value) {
        double t = Math.max(0.0D, Math.min(1.0D, (value - edge0) / Math.max(1.0E-6D, edge1 - edge0)));
        return t * t * (3.0D - 2.0D * t);
    }

    /** Full-bright spherical mesh used for the gathered muzzle plasma and the beam's impact bloom. */
    private static void renderEnergySphere(PoseStack ps, VertexConsumer vc, Vec3 center,
                                           double radius, Tint tint, double rotation) {
        if (radius <= 0.0D) return;
        PoseStack.Pose pose = ps.last();
        int latitudes = 12;
        int longitudes = 24;
        for (int lat = 0; lat < latitudes; lat++) {
            double theta0 = Math.PI * lat / latitudes;
            double theta1 = Math.PI * (lat + 1) / latitudes;
            for (int lon = 0; lon < longitudes; lon++) {
                double phi0 = rotation + Math.PI * 2.0D * lon / longitudes;
                double phi1 = rotation + Math.PI * 2.0D * (lon + 1) / longitudes;
                Vec3 p0 = spherePoint(center, radius, theta0, phi0);
                Vec3 p1 = spherePoint(center, radius, theta0, phi1);
                Vec3 p2 = spherePoint(center, radius, theta1, phi1);
                Vec3 p3 = spherePoint(center, radius, theta1, phi0);
                Vec3 normal = p0.add(p1).add(p2).add(p3).scale(0.25D).subtract(center).normalize();
                quad(vc, pose, p0, p1, p2, p3, tint,
                        lon / (float) longitudes, lat / (float) latitudes,
                        (lon + 1) / (float) longitudes, lat / (float) latitudes,
                        (lon + 1) / (float) longitudes, (lat + 1) / (float) latitudes,
                        lon / (float) longitudes, (lat + 1) / (float) latitudes, normal);
            }
        }
    }

    private static Vec3 spherePoint(Vec3 center, double radius, double theta, double phi) {
        double sinTheta = Math.sin(theta);
        return center.add(Math.cos(phi) * sinTheta * radius,
                Math.cos(theta) * radius,
                Math.sin(phi) * sinTheta * radius);
    }

    private static void renderMuzzleRings(PoseStack ps, VertexConsumer beam, Vec3 origin, Vec3 direction, float time, float pulse) {
        Vec3 normal = direction.lengthSqr() < 1.0E-6D ? new Vec3(0.0D, 0.0D, 1.0D) : direction.normalize();
        for (int i = 0; i < 3; i++) {
            renderRingFacing(ps, beam, origin.add(normal.scale(i * 0.09D)), normal,
                    0.35D + i * 0.27D + pulse * 0.12D, 0.055D,
                    new Tint(1.0F, 0.88F, 0.44F, 0.78F - i * 0.16F), time * 0.1F + i * 0.7F);
        }
    }

    private static void renderMissileLock(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                          BinahEntity boss, int ticks, float time) {
        int count = boss.getMissileTargetCountForRender();
        for (int i = 0; i < count; i++) {
            Vec3 target = boss.getMissileTargetForRender(i).subtract(boss.position());
            float pulse = 0.72F + 0.28F * (float)Math.sin(time * 0.42F + i);
            renderRing(ps, corona, target.add(0.0D, 0.08D, 0.0D), 3.3D + pulse * 0.65D, 0.14D,
                    new Tint(1.0F, 0.40F, 0.06F, 0.72F), time * 0.05F + i);
            renderRing(ps, beam, target.add(0.0D, 0.11D, 0.0D), 1.55D, 0.045D,
                    new Tint(1.0F, 0.88F, 0.43F, 0.92F), -time * 0.07F);
            for (int arm = 0; arm < 4; arm++) {
                double a = Math.PI * 0.5D * arm + Math.PI * 0.25D;
                Vec3 from = target.add(Math.cos(a) * 2.0D, 0.14D, Math.sin(a) * 2.0D);
                Vec3 to = target.add(Math.cos(a) * 3.8D, 0.14D, Math.sin(a) * 3.8D);
                renderTube(ps, beam, from, to, 0.045D, new Tint(1.0F, 0.77F, 0.26F, 0.92F), 0.0F);
            }
            // Tall, thin lock column is a real hollow tube mesh, not a particle column.
            renderTube(ps, corona, target.add(0.0D, 0.2D, 0.0D), target.add(0.0D, 7.5D + pulse * 2.0D, 0.0D),
                    0.20D, new Tint(1.0F, 0.48F, 0.07F, 0.30F), 0.0F);
        }
    }

    private static void renderMissiles(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                       BinahEntity boss, float partial, int ticks, float time) {
        int count = boss.getMissileTargetCountForRender();
        Vec3 origin = boss.getHeadPositionForRender().subtract(boss.position()).add(0.0D, 2.0D, 0.0D);
        for (int i = 0; i < count; i++) {
            Vec3 target = boss.getMissileTargetForRender(i).subtract(boss.position());
            Vec3 position = boss.getMissilePositionForRender(i, partial).subtract(boss.position());
            Vec3 travel = position.subtract(origin).normalize();
            if (travel.lengthSqr() < 1.0E-5D) travel = target.subtract(origin).normalize();
            Vec3 nose = position.add(travel.scale(0.82D));
            Vec3 tail = position.subtract(travel.scale(0.74D));
            float flicker = 0.86F + 0.14F * (float)Math.sin(time * 0.6F + i * 2.0F);
            renderTube(ps, beam, tail, nose, 0.19D, new Tint(1.0F, 0.74F, 0.29F, 0.98F), 0.0F);
            renderCone(ps, beam, nose, travel, 0.19D, 0.015D, 0.52D,
                    new Tint(1.0F, 0.97F, 0.78F, 1.0F));
            renderRingFacing(ps, corona, tail, travel.scale(-1.0D), 0.31D, 0.045D,
                    new Tint(1.0F, 0.55F, 0.14F, 0.85F), time * 0.2F + i);
            renderTube(ps, corona, tail.subtract(travel.scale(1.65D)), tail, 0.42D,
                    new Tint(1.0F, 0.37F, 0.055F, 0.48F * flicker), 0.0F);
            Vec3 side = perpendicular(travel);
            Vec3 up = travel.cross(side).normalize();
            for (int fin = 0; fin < 4; fin++) {
                Vec3 axis = side.scale(Math.cos(fin * Math.PI * 0.5D)).add(up.scale(Math.sin(fin * Math.PI * 0.5D)));
                renderTube(ps, beam, tail.subtract(travel.scale(0.15D)), tail.subtract(travel.scale(0.63D)).add(axis.scale(0.47D)),
                        0.065D, new Tint(1.0F, 0.54F, 0.11F, 0.96F), 0.0F);
            }
            if (ticks >= 34) {
                float impact = clamp((ticks - 34 + partial) / 6.0F);
                renderRing(ps, corona, target.add(0.0D, 0.12D, 0.0D), 2.0D + impact * 5.5D, 0.18D,
                        new Tint(1.0F, 0.52F, 0.10F, (1.0F - impact * 0.55F) * 0.80F), time * 0.04F + i);
            }
        }
    }

    private static void renderSandstorm(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                        BinahEntity boss, int ticks, float time) {
        Minecraft minecraft = Minecraft.getInstance();
        int count = boss.getSandstormTargetCountForRender();
        for (int i = 0; i < count; i++) {
            Vec3 targetWorld = boss.getSandstormTargetForRender(i);
            if (minecraft.player != null && targetWorld.distanceToSqr(minecraft.player.position()) > 160.0D * 160.0D) continue;
            Vec3 center = targetWorld.subtract(boss.position());
            float fade = clamp(Math.min((ticks - 28.0F) / 10.0F, (138.0F - ticks) / 12.0F));
            renderRing(ps, corona, center.add(0.0D, 0.08D, 0.0D), 2.5D + (float)Math.sin(time * 0.08F + i) * 0.35D,
                    0.11D, new Tint(1.0F, 0.57F, 0.16F, fade * 0.54F), time * 0.025F);
            for (int strand = 0; strand < 3; strand++) {
                renderHelixAround(ps, beam, center, 1.7D + strand * 0.46D, 3.9D + strand * 0.8D,
                        3.0D + strand * 0.65D, time * (0.10F + strand * 0.025F) + i * 1.8F,
                        new Tint(1.0F, 0.62F + strand * 0.08F, 0.21F, fade * (0.70F - strand * 0.12F)));
            }
        }
        // Large layered field rings communicate the full 112-block attack zone.
        float wave = 0.5F + 0.5F * (float)Math.sin(time * 0.11F);
        renderRing(ps, corona, new Vec3(0.0D, 0.16D, 0.0D), 42.0D + wave * 5.0D, 0.18D,
                new Tint(1.0F, 0.47F, 0.08F, 0.20F), time * 0.018F);
        renderRing(ps, corona, new Vec3(0.0D, 0.19D, 0.0D), 82.0D + wave * 7.0D, 0.12D,
                new Tint(1.0F, 0.42F, 0.06F, 0.12F), -time * 0.013F);
        renderRing(ps, beam, new Vec3(0.0D, 0.22D, 0.0D), BinahEntity.SANDSTORM_RADIUS, 0.075D,
                new Tint(1.0F, 0.72F, 0.30F, 0.18F), time * 0.024F);
    }

    private static void renderRoar(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                   Vec3 head, int ticks, float time) {
        // The shockwave spreads horizontally from the head; use an up-facing ring, not a vertical hoop.
        float p = clamp((ticks + 1.0F) / 22.0F);
        double radius = p * BinahEntity.ROAR_RADIUS;
        Vec3 groundWave = head.add(0.0D, -1.1D, 0.0D);
        renderRingFacing(ps, corona, groundWave, new Vec3(0.0D, 1.0D, 0.0D), radius, 0.34D,
                new Tint(1.0F, 0.62F, 0.15F, (1.0F - p * 0.45F) * 0.72F), time * 0.04F);
        renderRingFacing(ps, beam, groundWave.add(0.0D, 0.025D, 0.0D), new Vec3(0.0D, 1.0D, 0.0D), radius * 0.76D, 0.11D,
                new Tint(1.0F, 0.91F, 0.55F, (1.0F - p) * 0.78F), -time * 0.04F);
    }

    private static void renderStun(PoseStack ps, VertexConsumer beam, VertexConsumer corona,
                                   Vec3 head, int ticks, float time) {
        float pulse = 0.5F + 0.5F * (float)Math.sin(time * 0.18F);
        for (int i = 0; i < 3; i++) {
            renderRingFacing(ps, corona, head.add(0.0D, i * 0.65D, 0.0D), new Vec3(0.0D, 0.0D, 1.0D),
                    1.55D + i * 0.58D + pulse * 0.2D, 0.075D,
                    new Tint(1.0F, 0.78F, 0.35F, 0.42F - i * 0.08F), time * 0.07F + i);
        }
    }

    private static Vec3 clipBeam(BinahEntity boss, Vec3 origin, Vec3 direction, double maxDistance) {
        Vec3 requestedEnd = origin.add(direction.normalize().scale(maxDistance));
        BlockHitResult hit = boss.level().clip(new ClipContext(origin, requestedEnd,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, boss));
        return hit.getType() == BlockHitResult.Type.MISS ? requestedEnd : hit.getLocation();
    }

    /** Tapered solid warhead built from triangular faces; no entity or particle object is spawned. */
    private static void renderCone(PoseStack ps, VertexConsumer vc, Vec3 tip, Vec3 axis,
                                   double baseRadius, double tipRadius, double length, Tint tint) {
        Vec3 direction = axis.normalize();
        Vec3 base = tip.subtract(direction.scale(length));
        Vec3 side = perpendicular(direction);
        Vec3 up = direction.cross(side).normalize();
        PoseStack.Pose pose = ps.last();
        int sides = 12;
        for (int i = 0; i < sides; i++) {
            double a0 = Math.PI * 2.0D * i / sides;
            double a1 = Math.PI * 2.0D * (i + 1) / sides;
            Vec3 p0 = base.add(side.scale(Math.cos(a0) * baseRadius)).add(up.scale(Math.sin(a0) * baseRadius));
            Vec3 p1 = base.add(side.scale(Math.cos(a1) * baseRadius)).add(up.scale(Math.sin(a1) * baseRadius));
            Vec3 q0 = tip.add(side.scale(Math.cos(a0) * tipRadius)).add(up.scale(Math.sin(a0) * tipRadius));
            Vec3 q1 = tip.add(side.scale(Math.cos(a1) * tipRadius)).add(up.scale(Math.sin(a1) * tipRadius));
            Vec3 normal = p0.subtract(base).add(p1.subtract(base)).normalize();
            quad(vc, pose, p0, p1, q1, q0, tint,
                    i / (float)sides, 0, (i + 1) / (float)sides, 0,
                    (i + 1) / (float)sides, 1, i / (float)sides, 1, normal);
        }
    }

    private static void renderSpiral(PoseStack ps, VertexConsumer vc, Vec3 start, Vec3 end,
                                     double radius, double turns, double tubeRadius, Tint tint, double phase) {
        Vec3 direction = end.subtract(start).normalize();
        Vec3 side = perpendicular(direction);
        Vec3 up = direction.cross(side).normalize();
        Vec3 previous = null;
        int segments = Math.max(24, (int)(turns * 18.0D));
        for (int i = 0; i <= segments; i++) {
            double t = i / (double)segments;
            double angle = phase + t * Math.PI * 2.0D * turns;
            Vec3 point = start.lerp(end, t).add(side.scale(Math.cos(angle) * radius)).add(up.scale(Math.sin(angle) * radius));
            if (previous != null) renderTube(ps, vc, previous, point, tubeRadius, tint, 0.0F);
            previous = point;
        }
    }

    private static void renderHelixAround(PoseStack ps, VertexConsumer vc, Vec3 center,
                                          double radius, double height, double turns, double phase, Tint tint) {
        Vec3 previous = null;
        int segments = 64;
        for (int i = 0; i <= segments; i++) {
            double t = i / (double)segments;
            double a = phase + t * Math.PI * 2.0D * turns;
            Vec3 point = center.add(Math.cos(a) * radius, 0.15D + t * height, Math.sin(a) * radius);
            if (previous != null) renderTube(ps, vc, previous, point, 0.055D, tint, (float)t);
            previous = point;
        }
    }

    private static void renderRing(PoseStack ps, VertexConsumer vc, Vec3 center,
                                   double radius, double thickness, Tint tint, double phase) {
        int segments = 64;
        PoseStack.Pose pose = ps.last();
        for (int i = 0; i < segments; i++) {
            double a0 = phase + Math.PI * 2.0D * i / segments;
            double a1 = phase + Math.PI * 2.0D * (i + 1) / segments;
            Vec3 o0 = center.add(Math.cos(a0) * (radius + thickness), 0.0D, Math.sin(a0) * (radius + thickness));
            Vec3 o1 = center.add(Math.cos(a1) * (radius + thickness), 0.0D, Math.sin(a1) * (radius + thickness));
            Vec3 i1 = center.add(Math.cos(a1) * Math.max(0.0D, radius - thickness), 0.0D, Math.sin(a1) * Math.max(0.0D, radius - thickness));
            Vec3 i0 = center.add(Math.cos(a0) * Math.max(0.0D, radius - thickness), 0.0D, Math.sin(a0) * Math.max(0.0D, radius - thickness));
            // Winding is explicitly upward-facing so the ring remains visible with back-face culling.
            quad(vc, pose, o0, i0, i1, o1, tint, 0, 0, 0, 1, 1, 1, 1, 0, new Vec3(0, 1, 0));
        }
    }

    private static void renderRingFacing(PoseStack ps, VertexConsumer vc, Vec3 center, Vec3 normal,
                                         double radius, double thickness, Tint tint, double phase) {
        Vec3 n = normal.normalize();
        Vec3 u = perpendicular(n);
        Vec3 v = n.cross(u).normalize();
        PoseStack.Pose pose = ps.last();
        int segments = 48;
        for (int i = 0; i < segments; i++) {
            double a0 = phase + Math.PI * 2.0D * i / segments;
            double a1 = phase + Math.PI * 2.0D * (i + 1) / segments;
            Vec3 o0 = center.add(u.scale(Math.cos(a0) * (radius + thickness))).add(v.scale(Math.sin(a0) * (radius + thickness)));
            Vec3 o1 = center.add(u.scale(Math.cos(a1) * (radius + thickness))).add(v.scale(Math.sin(a1) * (radius + thickness)));
            Vec3 i1 = center.add(u.scale(Math.cos(a1) * Math.max(0.0D, radius - thickness))).add(v.scale(Math.sin(a1) * Math.max(0.0D, radius - thickness)));
            Vec3 i0 = center.add(u.scale(Math.cos(a0) * Math.max(0.0D, radius - thickness))).add(v.scale(Math.sin(a0) * Math.max(0.0D, radius - thickness)));
            quad(vc, pose, o0, o1, i1, i0, tint, 0, 0, 1, 0, 1, 1, 0, 1, n);
        }
    }

    private static void renderTube(PoseStack ps, VertexConsumer vc, Vec3 start, Vec3 end,
                                   double radius, Tint tint, float textureOffset) {
        Vec3 axis = end.subtract(start);
        double length = axis.length();
        if (length < 1.0E-4D || radius <= 0.0D) return;
        Vec3 direction = axis.scale(1.0D / length);
        Vec3 side = perpendicular(direction);
        Vec3 up = direction.cross(side).normalize();
        PoseStack.Pose pose = ps.last();
        int sides = 10;
        for (int i = 0; i < sides; i++) {
            double a0 = Math.PI * 2.0D * i / sides;
            double a1 = Math.PI * 2.0D * (i + 1) / sides;
            Vec3 n0 = side.scale(Math.cos(a0)).add(up.scale(Math.sin(a0))).normalize();
            Vec3 n1 = side.scale(Math.cos(a1)).add(up.scale(Math.sin(a1))).normalize();
            Vec3 s0 = start.add(n0.scale(radius));
            Vec3 s1 = start.add(n1.scale(radius));
            Vec3 e1 = end.add(n1.scale(radius));
            Vec3 e0 = end.add(n0.scale(radius));
            float u0 = i / (float)sides;
            float u1 = (i + 1) / (float)sides;
            quad(vc, pose, s0, s1, e1, e0, tint, u0, textureOffset, u1, textureOffset,
                    u1, 1.0F + textureOffset, u0, 1.0F + textureOffset, n0.add(n1).normalize());
        }
    }

    private static void quad(VertexConsumer vc, PoseStack.Pose pose,
                             Vec3 a, Vec3 b, Vec3 c, Vec3 d, Tint tint,
                             float au, float av, float bu, float bv,
                             float cu, float cv, float du, float dv, Vec3 normal) {
        vertex(vc, pose, a, au, av, tint, normal);
        vertex(vc, pose, b, bu, bv, tint, normal);
        vertex(vc, pose, c, cu, cv, tint, normal);
        vertex(vc, pose, d, du, dv, tint, normal);
    }

    private static void vertex(VertexConsumer vc, PoseStack.Pose pose, Vec3 p,
                               float u, float v, Tint tint, Vec3 normal) {
        Matrix4f matrix = pose.pose();
        Matrix3f normalMatrix = pose.normal();
        vc.vertex(matrix, (float)p.x, (float)p.y, (float)p.z)
                .color(channel(tint.r), channel(tint.g), channel(tint.b), channel(tint.a))
                .uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(LightTexture.FULL_BRIGHT)
                .normal(normalMatrix, (float)normal.x, (float)normal.y, (float)normal.z)
                .endVertex();
    }

    private static Vec3 perpendicular(Vec3 direction) {
        Vec3 ref = Math.abs(direction.y) < 0.92D ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 value = direction.cross(ref);
        if (value.lengthSqr() < 1.0E-7D) value = direction.cross(new Vec3(0, 0, 1));
        return value.normalize();
    }

    private static int channel(float value) {
        return Math.max(0, Math.min(255, Math.round(value * 255.0F)));
    }

    private static float clamp(float value) {
        return Math.max(0.0F, Math.min(1.0F, value));
    }

    private record Tint(float r, float g, float b, float a) {}
}
