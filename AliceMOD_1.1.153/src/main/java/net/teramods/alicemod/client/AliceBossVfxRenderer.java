package net.teramods.alicemod.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceBossEntity;
import org.joml.Matrix4f;

import java.util.List;

/** Entirely mesh-based cinematic renderer for Alice Boss's 10s charge / 5s beam. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class AliceBossVfxRenderer {
    private AliceBossVfxRenderer() {}

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        AABB search = AABB.ofSize(cameraPos, 320.0D, 240.0D, 320.0D);
        List<AliceBossEntity> bosses = mc.level.getEntitiesOfClass(AliceBossEntity.class, search,
                boss -> boss.isAlive() && boss.getUltimateTicks() > 0);
        if (bosses.isEmpty()) return;

        PoseStack stack = event.getPoseStack();
        stack.pushPose();
        stack.translate(-cameraPos.x, -cameraPos.y, -cameraPos.z);
        Matrix4f matrix = stack.last().pose();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        float partial = event.getPartialTick();
        for (AliceBossEntity boss : bosses) drawBoss(buffer, matrix, boss, partial, cameraPos);
        BufferUploader.drawWithShader(buffer.end());

        RenderSystem.enableCull();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
        stack.popPose();
    }

    private static void drawBoss(BufferBuilder out, Matrix4f matrix, AliceBossEntity boss,
                                 float partial, Vec3 camera) {
        int ticks = boss.getUltimateTicks();
        Vec3 muzzle = boss.getUltimateMuzzlePosition(partial);
        if (ticks <= AliceBossEntity.ULTIMATE_CHARGE_TICKS) {
            float charge = Mth.clamp((ticks + partial) / AliceBossEntity.ULTIMATE_CHARGE_TICKS, 0.0F, 1.0F);
            float pulse = 1.0F + 0.075F * Mth.sin((ticks + partial) * 0.28F);
            float coreRadius = (0.28F + charge * 1.45F) * pulse;
            drawSphere(out, matrix, muzzle, coreRadius, .92F, .96F, 1.0F, .90F, 12, 20);
            drawSphere(out, matrix, muzzle, coreRadius * 1.22F, .15F, .72F, 1.0F, .28F, 10, 18);
            drawSphere(out, matrix, muzzle, coreRadius * 1.48F, .48F, .25F, 1.0F, .15F, 8, 16);
            drawDistortionRings(out, matrix, muzzle, 2.2F + charge * .9F, ticks + partial, .28F + charge * .3F);
            drawSuctionStreams(out, matrix, muzzle, ticks + partial, charge);
            if (ticks >= 140) {
                float fracture = Mth.clamp((ticks + partial - 140.0F) / 60.0F, 0.0F, 1.0F);
                drawSpaceCracks(out, matrix, muzzle, 2.4F + fracture * .85F, ticks + partial, fracture);
            }
        } else {
            float fire = Mth.clamp((ticks + partial - AliceBossEntity.ULTIMATE_CHARGE_TICKS)
                    / AliceBossEntity.ULTIMATE_FIRE_TICKS, 0.0F, 1.0F);
            Vec3 direction = boss.getLookAngle().normalize();
            double length = Math.max(0.0D, boss.getUltimateBeamLength());
            Vec3 end = muzzle.add(direction.scale(length));
            drawBeam(out, matrix, muzzle, end, 3.0F, .18F + .06F * Mth.sin(ticks * .45F));
            drawSphere(out, matrix, muzzle.add(direction.scale(.8)), 1.25F, .88F, .96F, 1.0F, .8F, 8, 16);
            drawBeamVictimEffects(out, matrix, boss, muzzle, direction, length, camera, fire);
            // Fractured-space shards continue to orbit the muzzle while the ray is active.
            drawSpaceCracks(out, matrix, muzzle, 3.0F, ticks + partial, .24F);
        }
    }

    private static void drawBeamVictimEffects(BufferBuilder out, Matrix4f matrix, AliceBossEntity boss,
                                               Vec3 start, Vec3 direction, double length, Vec3 camera, float fire) {
        if (length <= 0.0D) return;
        AABB area = new AABB(start, start.add(direction.scale(length))).inflate(4.2D);
        for (LivingEntity target : boss.level().getEntitiesOfClass(LivingEntity.class, area,
                e -> e != boss && e.isAlive() && !e.isAlliedTo(boss))) {
            Vec3 center = target.getBoundingBox().getCenter();
            Vec3 rel = center.subtract(start);
            double along = rel.dot(direction);
            if (along < 0 || along > length) continue;
            if (rel.subtract(direction.scale(along)).length() > 3.6 + target.getBbWidth() * .5) continue;
            float radius = (float) Math.max(.55, Math.min(1.65, target.getBbWidth() * .72 + .35));
            float flicker = .58F + .25F * Mth.sin((boss.tickCount + fire * 20.0F) * .8F);
            drawSphere(out, matrix, center, radius, .92F, .98F, 1.0F, flicker, 7, 12);
            drawDistortionRings(out, matrix, center, radius * 1.45F, boss.tickCount * .5F, flicker * .35F);
        }
    }

    private static void drawSphere(BufferBuilder out, Matrix4f m, Vec3 c, float r,
                                   float cr, float cg, float cb, float alpha, int latitudes, int longitudes) {
        for (int lat = 0; lat < latitudes; lat++) {
            double v0 = -Math.PI / 2.0 + Math.PI * lat / latitudes;
            double v1 = -Math.PI / 2.0 + Math.PI * (lat + 1) / latitudes;
            for (int lon = 0; lon < longitudes; lon++) {
                double u0 = Math.PI * 2.0 * lon / longitudes;
                double u1 = Math.PI * 2.0 * (lon + 1) / longitudes;
                Vec3 a = sphere(c, r, v0, u0);
                Vec3 b = sphere(c, r, v0, u1);
                Vec3 d = sphere(c, r, v1, u0);
                Vec3 e = sphere(c, r, v1, u1);
                tri(out, m, a, d, b, cr, cg, cb, alpha);
                tri(out, m, b, d, e, cr, cg, cb, alpha);
            }
        }
    }

    private static Vec3 sphere(Vec3 c, double r, double latitude, double longitude) {
        double horizontal = Math.cos(latitude);
        return c.add(Math.cos(longitude) * horizontal * r,
                Math.sin(latitude) * r, Math.sin(longitude) * horizontal * r);
    }

    private static void drawDistortionRings(BufferBuilder out, Matrix4f m, Vec3 center,
                                            float radius, float time, float alpha) {
        int segments = 64;
        for (int plane = 0; plane < 3; plane++) {
            for (int i = 0; i < segments; i++) {
                double a0 = i * Math.PI * 2.0 / segments + time * .012F * (plane == 1 ? -1 : 1);
                double a1 = (i + 1) * Math.PI * 2.0 / segments + time * .012F * (plane == 1 ? -1 : 1);
                float wobble0 = 1.0F + .035F * Mth.sin((float) a0 * 7.0F + time * .1F);
                float wobble1 = 1.0F + .035F * Mth.sin((float) a1 * 7.0F + time * .1F);
                Vec3 p0 = ringPoint(center, radius * wobble0, a0, plane);
                Vec3 p1 = ringPoint(center, radius * wobble1, a1, plane);
                ribbon(out, m, p0, p1, .035F, plane == 2 ? .65F : .10F,
                        plane == 1 ? .36F : .78F, 1.0F, alpha);
            }
        }
    }

    private static Vec3 ringPoint(Vec3 c, double r, double a, int plane) {
        if (plane == 0) return c.add(Math.cos(a) * r, Math.sin(a) * r, 0);
        if (plane == 1) return c.add(Math.cos(a) * r, 0, Math.sin(a) * r);
        return c.add(0, Math.cos(a) * r, Math.sin(a) * r);
    }

    private static void drawSuctionStreams(BufferBuilder out, Matrix4f m, Vec3 center, float time, float charge) {
        int streams = 24;
        for (int s = 0; s < streams; s++) {
            double base = Math.PI * 2.0 * s / streams;
            Vec3 previous = null;
            for (int step = 0; step <= 18; step++) {
                double t = step / 18.0;
                double radius = 4.8 * (1.0 - t) + .25;
                double angle = base + time * .025 + t * Math.PI * 2.2;
                double y = Math.sin(angle * .72 + base) * (1.0 - t) * 2.1;
                Vec3 point = center.add(Math.cos(angle) * radius, y, Math.sin(angle) * radius);
                if (previous != null) {
                    float taper = (float) (1.0 - t * .75);
                    ribbon(out, m, previous, point, .018F + taper * .024F,
                            (s & 1) == 0 ? .18F : .58F, (s & 1) == 0 ? .78F : .26F,
                            1.0F, .10F + charge * .18F);
                }
                previous = point;
            }
        }
    }

    private static void drawSpaceCracks(BufferBuilder out, Matrix4f m, Vec3 center,
                                        float radius, float time, float strength) {
        int cracks = 24;
        for (int i = 0; i < cracks; i++) {
            double longitude = i * Math.PI * 2.0 / cracks + Math.sin(i * 8.1) * .05;
            double latitude = -.88 + (i % 7) * .29;
            Vec3 previous = sphere(center, radius, latitude, longitude);
            int segments = 5 + (i % 4);
            for (int j = 1; j <= segments; j++) {
                double t = j / (double) segments;
                double jitter = Math.sin(time * .08 + i * 3.7 + j * 5.2) * .035;
                Vec3 point = sphere(center, radius * (1.0 + jitter),
                        latitude + t * (.50 + (i % 3) * .12), longitude + t * (.16 + (i % 4) * .035));
                ribbon(out, m, previous, point, .025F + strength * .045F,
                        .78F, .94F, 1.0F, .12F + strength * .46F);
                previous = point;
            }
        }
    }

    private static void drawBeam(BufferBuilder out, Matrix4f m, Vec3 start, Vec3 end,
                                 float radius, float pulse) {
        Vec3 delta = end.subtract(start);
        double length = delta.length();
        if (length < .01) return;
        Vec3 direction = delta.scale(1.0 / length);
        Vec3 reference = Math.abs(direction.y) < .92 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 right = direction.cross(reference).normalize();
        Vec3 up = direction.cross(right).normalize();
        int segments = 28;
        float[] scales = { 1.0F, .72F, .36F, .16F };
        float[][] colors = { { .15F, .40F, 1.0F }, { .40F, .24F, 1.0F }, { .10F, .82F, 1.0F }, { .94F, .99F, 1.0F } };
        float[] alphas = { .12F, .18F, .36F, .92F };
        for (int shell = 0; shell < scales.length; shell++) {
            float shellRadius = radius * scales[shell] * (1.0F + pulse * (shell == 0 ? .04F : .015F));
            for (int i = 0; i < segments; i++) {
                double a0 = Math.PI * 2.0 * i / segments;
                double a1 = Math.PI * 2.0 * (i + 1) / segments;
                Vec3 o0 = start.add(right.scale(Math.cos(a0) * shellRadius)).add(up.scale(Math.sin(a0) * shellRadius));
                Vec3 o1 = start.add(right.scale(Math.cos(a1) * shellRadius)).add(up.scale(Math.sin(a1) * shellRadius));
                Vec3 e0 = end.add(right.scale(Math.cos(a0) * shellRadius)).add(up.scale(Math.sin(a0) * shellRadius));
                Vec3 e1 = end.add(right.scale(Math.cos(a1) * shellRadius)).add(up.scale(Math.sin(a1) * shellRadius));
                float[] c = colors[shell];
                tri(out, m, o0, e0, o1, c[0], c[1], c[2], alphas[shell]);
                tri(out, m, o1, e0, e1, c[0], c[1], c[2], alphas[shell]);
            }
        }
        // Bright axial core gives the beam a solid, white-hot center.
        Vec3 coreEnd = start.add(direction.scale(length));
        drawSphere(out, m, coreEnd, .55F, .94F, .99F, 1.0F, .42F, 6, 12);
    }

    private static void ribbon(BufferBuilder out, Matrix4f m, Vec3 a, Vec3 b, float width,
                               float r, float g, float blue, float alpha) {
        Vec3 view = new Vec3(0, 1, 0);
        Vec3 side = b.subtract(a).cross(view).normalize();
        if (side.lengthSqr() < 1.0E-5) side = new Vec3(1, 0, 0);
        side = side.scale(width);
        Vec3 a0 = a.subtract(side), a1 = a.add(side), b0 = b.subtract(side), b1 = b.add(side);
        tri(out, m, a0, b0, a1, r, g, blue, alpha);
        tri(out, m, a1, b0, b1, r, g, blue, alpha);
    }

    private static void tri(BufferBuilder out, Matrix4f m, Vec3 a, Vec3 b, Vec3 c,
                            float r, float g, float blue, float alpha) {
        vertex(out, m, a, r, g, blue, alpha);
        vertex(out, m, b, r, g, blue, alpha);
        vertex(out, m, c, r, g, blue, alpha);
    }

    private static void vertex(BufferBuilder out, Matrix4f m, Vec3 p, float r, float g, float blue, float alpha) {
        out.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(r, g, blue, alpha).endVertex();
    }
}
