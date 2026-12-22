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
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;
import net.teramods.alicemod.client.vfx.VfxEngine;
import net.teramods.alicemod.client.vfx.VfxCompositionRenderer;

import org.joml.Matrix4f;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight custom 3D VFX renderer. Mesh effects are transient, depth-tested,
 * additive and client-only; the server sends compact cues rather than geometry.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class AliceVfxRenderer {
    private static final int MAX_EFFECTS = 256;
    private static final int MAX_TRAIL_POINTS = 18;
    private static final List<Effect> EFFECTS = new ArrayList<>();
    private static final Map<UUID, Trail> TRAILS = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> ERASURE_START_BY_ENTITY = new ConcurrentHashMap<>();
    private static long clientTick;

    private AliceVfxRenderer() {}

    public static synchronized void enqueue(int type, double x, double y, double z,
                                             double endX, double endY, double endZ,
                                             float scale, float rotation, int seed) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (EFFECTS.size() >= MAX_EFFECTS) {
            if (type != 10) return;
            int replace = -1;
            for (int i = 0; i < EFFECTS.size(); i++) {
                if (EFFECTS.get(i).type() != 10) { replace = i; break; }
            }
            if (replace < 0) replace = 0; // preserve the newest shockwave-authorized erase cue
            EFFECTS.remove(replace);
        }
        int life = switch (type) {
            case 0 -> 13; case 1 -> 23; case 2 -> 15; case 3 -> 26;
            case 4 -> 24; case 5 -> 17; case 6 -> 12; case 7 -> 28; case 9 -> 19; case 10 -> 60; case 11 -> 200; default -> 18;
        };
        float maximumScale = type == 11 ? 110.0F : 36.0F;
        EFFECTS.add(new Effect(type, new Vec3(x, y, z), new Vec3(endX, endY, endZ),
                Mth.clamp(scale, .12f, maximumScale), rotation, seed, clientTick, life));
        if (type == 10) ERASURE_START_BY_ENTITY.put(seed, clientTick);
    }

    /** Called by entity renderers to build a camera-facing ribbon behind moving cores. */
    public static void recordTrail(UUID id, Vec3 position) {
        if (id == null || position == null || AliceConfig.VFX_QUALITY.get() < 1) return;
        Trail trail = TRAILS.computeIfAbsent(id, ignored -> new Trail());
        synchronized (trail) {
            TrailPoint last = trail.points.peekLast();
            if (last == null || last.position.distanceToSqr(position) > 0.0016) {
                trail.points.addLast(new TrailPoint(position, clientTick));
                while (trail.points.size() > MAX_TRAIL_POINTS) trail.points.removeFirst();
            }
            while (!trail.points.isEmpty() && clientTick - trail.points.peekFirst().tick > 7) trail.points.removeFirst();
            trail.lastSeen = clientTick;
        }
    }

    /** Backwards-compatible cinematic overload used by projectile renderers. */
    public static void recordTrail(UUID id, Vec3 position, boolean cinematic) {
        if (id == null || position == null || AliceConfig.VFX_QUALITY.get() < 1) return;
        recordTrail(id, position);
        Trail trail = TRAILS.get(id);
        if (trail != null) {
            synchronized (trail) { trail.cinematic = cinematic; }
        }
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        clientTick++;
        VfxEngine.tick();
        synchronized (AliceVfxRenderer.class) {
            EFFECTS.removeIf(effect -> clientTick - effect.created >= effect.life);
        }
        TRAILS.entrySet().removeIf(entry -> clientTick - entry.getValue().lastSeen > 6);
        ERASURE_START_BY_ENTITY.entrySet().removeIf(entry -> clientTick - entry.getValue() > 60L);
        if (Minecraft.getInstance().level == null) {
            synchronized (AliceVfxRenderer.class) { EFFECTS.clear(); }
            TRAILS.clear();
            ERASURE_START_BY_ENTITY.clear();
        }
    }

    /** The real entity model is clipped only during the final part of a shockwave-authorized erasure. */
    /** Shared gate used by the dispatcher mixin and the Forge living-render fallback. */
    public static boolean shouldHideErasureModel(int entityId) {
        Long started = ERASURE_START_BY_ENTITY.get(entityId);
        return started != null && clientTick - started >= 12L;
    }

    @SubscribeEvent
    public static void hideCompletedErasureModel(RenderLivingEvent.Pre<?, ?> event) {
        // Fallback for render paths which still post RenderLivingEvent.Pre.
        if (shouldHideErasureModel(event.getEntity().getId())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void renderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        int quality = AliceConfig.VFX_QUALITY.get();
        final boolean hideNonDigitalEffects = quality <= 0;
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        List<Effect> active;
        synchronized (AliceVfxRenderer.class) { active = new ArrayList<>(EFFECTS); }
        active.removeIf(effect -> !isVisible(effect, cameraPos)
                || (hideNonDigitalEffects && effect.type() != 10));
        if (hideNonDigitalEffects && active.isEmpty()) return; // digital-erasure geometry remains available at lowest VFX setting
        quality = Math.max(1, quality);
        boolean hasTrail = false;
        var compositionEffects = VfxEngine.snapshot();
        for (Trail trail : TRAILS.values()) {
            synchronized (trail) {
                if (trail.points.size() >= 2) { hasTrail = true; break; }
            }
        }
        // Avoid ending/submitting an empty BufferBuilder when a trail has only its first point
        // or a transient cue has already moved outside the recipient's visible radius.
        if (active.isEmpty() && !hasTrail && compositionEffects.isEmpty()) return;

        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        poseStack.translate(-cameraPos.x, -cameraPos.y, -cameraPos.z);
        Matrix4f matrix = poseStack.last().pose();

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        if (!active.isEmpty() || hasTrail) {
            BufferBuilder builder = Tesselator.getInstance().getBuilder();
            builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
            for (Effect effect : active) {
                float t = Mth.clamp((clientTick - effect.created + event.getPartialTick()) / effect.life, 0.0f, 1.0f);
                drawEffect(builder, matrix, effect, t, quality, cameraPos);
            }
            org.joml.Vector3f cameraLook = camera.getLookVector();
            drawTrails(builder, matrix, cameraPos, new Vec3(cameraLook.x(), cameraLook.y(), cameraLook.z()), quality);
            BufferUploader.drawWithShader(builder.end());
        }
        if (!compositionEffects.isEmpty()) {
            VfxCompositionRenderer.render(compositionEffects, VfxEngine.clientTick(), event.getPartialTick(),
                    matrix, cameraPos, quality);
        }

        RenderSystem.enableCull();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        poseStack.popPose();
    }


    private static boolean isVisible(Effect effect, Vec3 cameraPos) {
        if (effect.type == 11) return effect.position.distanceToSqr(cameraPos) <= 272.0 * 272.0;
        if (effect.type == 10) return effect.position.distanceToSqr(cameraPos) <= 180.0 * 180.0;
        if (effect.type == 6) {
            Vec3 axis = effect.end.subtract(effect.position);
            double lengthSqr = axis.lengthSqr();
            if (lengthSqr < 0.0004) return false;
            double along = Mth.clamp((float)cameraPos.subtract(effect.position).dot(axis) / (float)lengthSqr, 0.0f, 1.0f);
            Vec3 nearest = effect.position.add(axis.scale(along));
            return nearest.distanceToSqr(cameraPos) <= 112.0 * 112.0;
        }
        return effect.position.distanceToSqr(cameraPos) <= 112.0 * 112.0;
    }

    private static void drawEffect(BufferBuilder out, Matrix4f m, Effect e, float t, int quality, Vec3 camera) {
        float fade = easeOut(t);
        float pulse = .88f + .12f * Mth.sin((t * 5.0f + (e.seed & 255) * .01f) * Mth.PI);
        float scale = e.scale * pulse;
        int segments = quality >= 3 ? 72 : quality == 2 ? 48 : 28;
        switch (e.type) {
            case 0 -> drawOrb(out, m, e.position, scale, fade, quality, e.seed);
            case 1 -> drawRing(out, m, e.position, scale * (.58f + .82f * t), fade, e.rotation, segments, 0.0f);
            case 2 -> drawSlash(out, m, e.position, scale * (1.0f + .10f * t), fade, e.rotation, segments, e.seed);
            case 3 -> drawShockwave(out, m, e.position, scale * (.42f + 1.05f * t), fade, segments);
            case 4 -> drawSpiral(out, m, e.position, scale * (.65f + .45f * t), fade, e.rotation, quality);
            case 5 -> drawShield(out, m, e.position, scale * (1.0f + .08f * t), fade, e.rotation, segments);
            case 6 -> drawBeam(out, m, e.position, e.end, scale, fade, quality);
            case 7 -> drawPillar(out, m, e.position, scale, fade, e.rotation, segments);
            case 9 -> drawShardBurst(out, m, e.position, scale, fade, e.rotation, e.seed);
            case 10 -> drawDigitalDisintegration(out, m, e, t);
            case 11 -> drawDigitalTornado(out, m, e, t, quality);
            default -> {
                drawOrb(out, m, e.position, scale * .62f, fade, quality, e.seed);
                drawShockwave(out, m, e.position, scale, fade, segments);
            }
        }
    }

    private static void drawOrb(BufferBuilder out, Matrix4f m, Vec3 p, float size, float alpha, int quality, int seed) {
        float radius = size * (.28f + .18f * alpha);
        int latitudes = quality >= 3 ? 12 : 8;
        int longitudes = quality >= 3 ? 22 : 16;
        // Three transparent shells give the core a refractive, volumetric edge.
        for (int shell = 0; shell < 3; shell++) {
            float r = radius * (1.0f + shell * .34f);
            float a = alpha * (shell == 0 ? .88f : shell == 1 ? .33f : .16f);
            float cr = shell == 0 ? .62f : shell == 1 ? .12f : .55f;
            float cg = shell == 0 ? .96f : shell == 1 ? .66f : .28f;
            float cb = shell == 0 ? 1.00f : shell == 1 ? 1.00f : 1.00f;
            for (int lat = 0; lat < latitudes; lat++) {
                float v0 = (float)lat / latitudes * Mth.PI - (float)Math.PI * .5f;
                float v1 = (float)(lat + 1) / latitudes * Mth.PI - (float)Math.PI * .5f;
                for (int lon = 0; lon < longitudes; lon++) {
                    float u0 = (float)lon / longitudes * (float)(Math.PI * 2.0);
                    float u1 = (float)(lon + 1) / longitudes * (float)(Math.PI * 2.0);
                    Vec3 a0 = sphere(p, r, v0, u0), a1 = sphere(p, r, v0, u1);
                    Vec3 b0 = sphere(p, r, v1, u0), b1 = sphere(p, r, v1, u1);
                    tri(out, m, a0, b0, a1, cr, cg, cb, a);
                    tri(out, m, a1, b0, b1, cr, cg, cb, a);
                }
            }
        }
        // A pair of narrow equatorial rings keep the sphere legible at a distance.
        drawRing(out, m, p, size * .46f, alpha * .45f, seed * .001f, 28, .04f);
        drawRing(out, m, p.add(0, size * .025f, 0), size * .61f, alpha * .18f, -seed * .001f, 28, .025f);
    }

    private static Vec3 sphere(Vec3 p, float r, float lat, float lon) {
        double c = Math.cos(lat);
        return p.add(Math.cos(lon) * c * r, Math.sin(lat) * r, Math.sin(lon) * c * r);
    }

    private static void drawRing(BufferBuilder out, Matrix4f m, Vec3 center, float radius, float alpha,
                                 float rotation, int segments, float yOffset) {
        float inner = radius * .90f;
        float outer = radius * 1.06f;
        for (int i = 0; i < segments; i++) {
            double a0 = rotation + Math.PI * 2.0 * i / segments;
            double a1 = rotation + Math.PI * 2.0 * (i + 1) / segments;
            float wobble0 = 1.0f + .035f * Mth.sin((float)a0 * 5.0f);
            float wobble1 = 1.0f + .035f * Mth.sin((float)a1 * 5.0f);
            Vec3 i0 = center.add(Math.cos(a0) * inner * wobble0, yOffset, Math.sin(a0) * inner * wobble0);
            Vec3 o0 = center.add(Math.cos(a0) * outer * wobble0, yOffset, Math.sin(a0) * outer * wobble0);
            Vec3 i1 = center.add(Math.cos(a1) * inner * wobble1, yOffset, Math.sin(a1) * inner * wobble1);
            Vec3 o1 = center.add(Math.cos(a1) * outer * wobble1, yOffset, Math.sin(a1) * outer * wobble1);
            tri(out, m, i0, o0, i1, .10f, .78f, 1.0f, alpha);
            tri(out, m, o0, o1, i1, .34f, .48f, 1.0f, alpha * .88f);
        }
    }

    private static void drawSlash(BufferBuilder out, Matrix4f m, Vec3 center, float size, float alpha,
                                  float yawDegrees, int segments, int seed) {
        // A curved crescent ribbon in a vertical plane, with a tapered, two-tone edge.
        double yaw = Math.toRadians(yawDegrees);
        Vec3 right = new Vec3(Math.cos(yaw), 0, -Math.sin(yaw));
        int count = Math.max(20, segments);
        for (int i = 0; i < count; i++) {
            double u0 = (double)i / count, u1 = (double)(i + 1) / count;
            double a0 = -1.18 + u0 * 2.36, a1 = -1.18 + u1 * 2.36;
            double taper0 = Math.pow(Math.sin(Math.PI * u0), .58);
            double taper1 = Math.pow(Math.sin(Math.PI * u1), .58);
            double r0 = size * (.92 + .06 * Math.sin(a0 * 3.0));
            double r1 = size * (.92 + .06 * Math.sin(a1 * 3.0));
            Vec3 p0 = center.add(right.scale(Math.cos(a0) * r0)).add(0, Math.sin(a0) * r0, 0);
            Vec3 p1 = center.add(right.scale(Math.cos(a1) * r1)).add(0, Math.sin(a1) * r1, 0);
            Vec3 q0 = center.add(right.scale(Math.cos(a0) * (r0 - .22 * size * taper0))).add(0, Math.sin(a0) * (r0 - .22 * size * taper0), 0);
            Vec3 q1 = center.add(right.scale(Math.cos(a1) * (r1 - .22 * size * taper1))).add(0, Math.sin(a1) * (r1 - .22 * size * taper1), 0);
            tri(out, m, p0, p1, q0, .10f, .72f, 1.0f, alpha * (float)taper0);
            tri(out, m, p1, q1, q0, .62f, .28f, 1.0f, alpha * .82f * (float)taper1);
            Vec3 inner0 = q0.lerp(center, .20);
            Vec3 inner1 = q1.lerp(center, .20);
            tri(out, m, q0, q1, inner0, .78f, .96f, 1.0f, alpha * .52f);
            tri(out, m, q1, inner1, inner0, .18f, .55f, 1.0f, alpha * .46f);
        }
        // Floating sparks break the perfect symmetry of the arc.
        for (int i = 0; i < 6; i++) {
            float u = ((seed >>> (i * 3)) & 255) / 255.0f;
            double a = -1.05 + u * 2.10;
            Vec3 point = center.add(right.scale(Math.cos(a) * size * (1.02 + u * .12)))
                    .add(0, Math.sin(a) * size * (1.02 + u * .12), 0);
            smallDiamond(out, m, point, .045f * size, .80f, .96f, 1.0f, alpha * .70f);
        }
    }

    private static void drawShockwave(BufferBuilder out, Matrix4f m, Vec3 center, float size, float alpha, int segments) {
        float radius = size * (.30f + .95f * (1.0f - alpha * .18f));
        drawRing(out, m, center, radius, alpha * .74f, 0, segments, .035f);
        drawRing(out, m, center.add(0, .018, 0), radius * .78f, alpha * .32f, .22f, segments, .022f);
        int rays = Math.max(12, segments / 3);
        for (int i = 0; i < rays; i++) {
            double a = Math.PI * 2 * i / rays;
            double r0 = radius * .88, r1 = radius * (1.02 + .10 * Math.sin(i * 12.9898));
            Vec3 p0 = center.add(Math.cos(a) * r0, .045, Math.sin(a) * r0);
            Vec3 p1 = center.add(Math.cos(a) * r1, .06, Math.sin(a) * r1);
            Vec3 p2 = center.add(Math.cos(a + .035) * r0, .045, Math.sin(a + .035) * r0);
            tri(out, m, p0, p1, p2, .35f, .86f, 1.0f, alpha * .26f);
        }
    }

    private static void drawSpiral(BufferBuilder out, Matrix4f m, Vec3 center, float size, float alpha,
                                   float rotation, int quality) {
        int segments = quality >= 3 ? 84 : quality == 2 ? 56 : 32;
        int strands = quality >= 2 ? 3 : 2;
        for (int strand = 0; strand < strands; strand++) {
            Vec3 previous = null;
            for (int i = 0; i <= segments; i++) {
                float t = (float)i / segments;
                double angle = rotation + t * Math.PI * 4.2 + strand * Math.PI * 2.0 / strands;
                double radius = size * (.20 + .22 * t) * (1.0 + .08 * Math.sin(t * 37 + strand));
                Vec3 point = center.add(Math.cos(angle) * radius, (t - .5) * size * 1.5,
                        Math.sin(angle) * radius);
                if (previous != null) {
                    Vec3 side = point.subtract(previous).normalize().cross(new Vec3(0, 0, 1)).normalize().scale(.025 * size);
                    ribbonSegment(out, m, previous, point, side, .10f, .72f, 1.0f, alpha * .70f);
                }
                previous = point;
            }
        }
    }

    private static void drawShield(BufferBuilder out, Matrix4f m, Vec3 center, float size, float alpha,
                                   float yawDegrees, int segments) {
        double yaw = Math.toRadians(yawDegrees);
        Vec3 right = new Vec3(Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 forward = new Vec3(Math.sin(yaw), 0, Math.cos(yaw));
        Vec3 origin = center.add(forward.scale(.30 * size));
        int count = Math.max(24, segments / 2);
        for (int i = 0; i < count; i++) {
            double a0 = -Math.PI * .48 + Math.PI * .96 * i / count;
            double a1 = -Math.PI * .48 + Math.PI * .96 * (i + 1) / count;
            Vec3 p0 = origin.add(right.scale(Math.sin(a0) * size)).add(0, Math.cos(a0) * size * .76, 0);
            Vec3 p1 = origin.add(right.scale(Math.sin(a1) * size)).add(0, Math.cos(a1) * size * .76, 0);
            Vec3 inner0 = origin.add(right.scale(Math.sin(a0) * size * .86)).add(0, Math.cos(a0) * size * .65, 0);
            Vec3 inner1 = origin.add(right.scale(Math.sin(a1) * size * .86)).add(0, Math.cos(a1) * size * .65, 0);
            tri(out, m, p0, p1, inner0, .13f, .72f, 1.0f, alpha * .18f);
            tri(out, m, p1, inner1, inner0, .36f, .92f, 1.0f, alpha * .22f);
        }
        // Curved perimeter rails, not a flat billboard.
        drawArcRail(out, m, origin, right, size, .76f * size, yaw, alpha, count);
    }

    private static void drawArcRail(BufferBuilder out, Matrix4f m, Vec3 origin, Vec3 right,
                                    float width, float height, double yaw, float alpha, int segments) {
        Vec3 prev = null;
        for (int i = 0; i <= segments; i++) {
            double a = -Math.PI * .48 + Math.PI * .96 * i / segments;
            Vec3 p = origin.add(right.scale(Math.sin(a) * width)).add(0, Math.cos(a) * height, 0);
            if (prev != null) {
                Vec3 side = new Vec3(0, .028 * width, 0);
                ribbonSegment(out, m, prev, p, side, .18f, .78f, 1.0f, alpha * .94f);
            }
            prev = p;
        }
    }

    private static void drawBeam(BufferBuilder out, Matrix4f m, Vec3 start, Vec3 end, float width,
                                 float alpha, int quality) {
        Vec3 axis = end.subtract(start);
        double length = axis.length();
        if (length < .02) return;
        Vec3 direction = axis.scale(1.0 / length);
        Vec3 seed = Math.abs(direction.y) < .88 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 right = direction.cross(seed).normalize();
        Vec3 up = direction.cross(right).normalize();
        int segments = quality >= 3 ? 10 : 8;
        float outer = Math.max(.055f, width * .42f);
        float inner = Math.max(.025f, width * .17f);
        for (int i = 0; i < segments; i++) {
            double a0 = Math.PI * 2 * i / segments, a1 = Math.PI * 2 * (i + 1) / segments;
            Vec3 r0 = right.scale(Math.cos(a0)).add(up.scale(Math.sin(a0)));
            Vec3 r1 = right.scale(Math.cos(a1)).add(up.scale(Math.sin(a1)));
            quad(out, m, start.add(r0.scale(outer)), start.add(r1.scale(outer)), end.add(r1.scale(outer)), end.add(r0.scale(outer)), .10f, .53f, 1.0f, alpha * .34f);
            quad(out, m, start.add(r0.scale(inner)), start.add(r1.scale(inner)), end.add(r1.scale(inner)), end.add(r0.scale(inner)), .80f, .95f, 1.0f, alpha * .80f);
        }
        // Hot core line floats inside the refractive outer shell.
        ribbonSegment(out, m, start, end, right.scale(inner * .20), .86f, .98f, 1.0f, alpha * .90f);
    }

    private static void drawPillar(BufferBuilder out, Matrix4f m, Vec3 base, float height, float alpha,
                                   float rotation, int segments) {
        float radius = height * .22f;
        drawRing(out, m, base.add(0, .04, 0), radius * 1.7f, alpha * .75f, rotation, segments, .02f);
        for (int strand = 0; strand < 4; strand++) {
            Vec3 previous = null;
            for (int i = 0; i <= segments; i++) {
                float t = (float)i / segments;
                double a = rotation + t * Math.PI * 4 + strand * Math.PI * .5;
                Vec3 point = base.add(Math.cos(a) * radius, t * height, Math.sin(a) * radius);
                if (previous != null) {
                    Vec3 side = new Vec3(-Math.sin(a), 0, Math.cos(a)).scale(.035 * height);
                    ribbonSegment(out, m, previous, point, side, .20f, .76f, 1.0f, alpha * .48f);
                }
                previous = point;
            }
        }
    }

    private static void drawTrails(BufferBuilder out, Matrix4f m, Vec3 camera, Vec3 look, int quality) {
        Vec3 view = look.normalize();
        for (Trail trail : TRAILS.values()) {
            synchronized (trail) {
                if (trail.points.size() < 2) continue;
                TrailPoint previous = null;
                int index = 0;
                int count = trail.points.size();
                for (TrailPoint point : trail.points) {
                    if (previous != null) {
                        float ageFade = Mth.clamp(1.0f - (clientTick - point.tick) / 7.0f, .06f, 1.0f);
                        Vec3 direction = point.position.subtract(previous.position);
                        Vec3 side = direction.cross(view);
                        if (side.lengthSqr() < 1.0E-5) side = new Vec3(0, 1, 0);
                        side = side.normalize().scale((trail.cinematic ? .052 : .035) + .012 * index);
                        float layer = index / Math.max(1.0f, count);
                        float alpha = ageFade * (trail.cinematic ? (.24f + .52f * layer) : (.14f + .40f * layer));
                        ribbonSegment(out, m, previous.position, point.position, side,
                                trail.cinematic ? .62f : .12f, trail.cinematic ? .88f : .72f, 1.0f, alpha);
                    }
                    previous = point;
                    index++;
                }
            }
        }
    }

    private static void ribbonSegment(BufferBuilder out, Matrix4f m, Vec3 a, Vec3 b, Vec3 halfWidth,
                                      float r, float g, float bl, float alpha) {
        Vec3 a0 = a.subtract(halfWidth), a1 = a.add(halfWidth);
        Vec3 b0 = b.subtract(halfWidth), b1 = b.add(halfWidth);
        quad(out, m, a0, a1, b1, b0, r, g, bl, alpha);
    }


    private static void drawShardBurst(BufferBuilder out, Matrix4f m, Vec3 center, float size,
                                       float alpha, float rotation, int seed) {
        int shards = 18;
        for (int i = 0; i < shards; i++) {
            float h1 = hash01(seed, i * 17 + 3);
            float h2 = hash01(seed, i * 31 + 11);
            float h3 = hash01(seed, i * 47 + 19);
            double angle = rotation + Math.PI * 2.0 * i / shards + (h1 - .5) * .28;
            double rise = (h2 - .36) * 1.55;
            double travel = size * (.18 + .82 * (1.0 - alpha));
            Vec3 tip = center.add(Math.cos(angle) * travel, rise * travel, Math.sin(angle) * travel);
            float crystal = size * (.055f + h3 * .055f) * (.85f + alpha * .15f);
            float cr = (i % 4 == 0) ? .72f : .12f;
            float cg = (i % 4 == 0) ? .32f : .82f;
            float cb = 1.0f;
            smallDiamond(out, m, tip, crystal, cr, cg, cb, alpha * (.42f + h2 * .35f));
            Vec3 tail = center.lerp(tip, .52);
            ribbonSegment(out, m, tail, tip, new Vec3(.018 * size, .012 * size, .018 * size),
                    .22f, .74f, 1.0f, alpha * .38f);
        }
    }

    /**
     * Procedural multi-layer neon data-fracture shell. Its sample distribution follows the
     * target's transmitted width/height rather than assuming a particular model or bone layout.
     */
    private static void drawDigitalDisintegration(BufferBuilder out, Matrix4f m, Effect e, float t) {
        float width = Mth.clamp(e.scale, 0.25F, 32.0F);
        float height = Mth.clamp(e.rotation, 0.5F, 64.0F);
        Vec3 origin = e.position.add(0.0D, height * 0.5D, 0.0D);
        int panels = 34 + (int)(t * 118.0F);
        float spread = width * (0.42F + t * 1.35F);
        float fade = Mth.clamp(1.0F - t, 0.0F, 1.0F);
        int[][] palette = {
                {35, 245, 255}, {35, 130, 255}, {255, 35, 225},
                {164, 65, 255}, {93, 255, 185}, {220, 75, 255}
        };
        for (int i = 0; i < panels; i++) {
            float h0 = hash01(e.seed, i * 19 + 1);
            float h1 = hash01(e.seed, i * 31 + 7);
            float h2 = hash01(e.seed, i * 47 + 13);
            float h3 = hash01(e.seed, i * 61 + 29);
            double angle = h0 * Math.PI * 2.0D;
            double y = (h1 - 0.5D) * height * (1.0D + t * 0.22D);
            double radial = width * (0.38D + h2 * 0.28D) + t * (0.18D + h3 * spread * 0.58D);
            Vec3 normal = new Vec3(Math.cos(angle), (h3 - 0.5D) * 0.34D, Math.sin(angle)).normalize();
            Vec3 tangent = new Vec3(-Math.sin(angle), 0.08D * (h1 - 0.5D), Math.cos(angle)).normalize();
            Vec3 up = new Vec3(0.0D, 1.0D, 0.0D);
            Vec3 drift = normal.scale(t * (0.35D + h3 * 1.05D))
                    .add((h2 - 0.5D) * t * 0.45D, (h0 - 0.5D) * t * 0.72D, (h1 - 0.5D) * t * 0.45D);
            Vec3 c = origin.add(normal.scale(radial)).add(0.0D, y, 0.0D).add(drift);
            float panelW = width * (0.035F + h2 * 0.12F) * (0.78F + t * 1.4F);
            float panelH = height * (0.018F + h3 * 0.065F) * (0.82F + t * 1.1F);
            if (i % 11 == 0) panelH *= 2.0F;
            Vec3 right = tangent.scale(panelW * 0.5D);
            Vec3 vertical = up.scale(panelH * 0.5D);
            Vec3 a = c.subtract(right).subtract(vertical);
            Vec3 b = c.add(right).subtract(vertical);
            Vec3 d = c.subtract(right).add(vertical);
            Vec3 cc = c.add(right).add(vertical);
            int[] color = palette[(i + (int)(t * 11.0F)) % palette.length];
            float r = color[0] / 255.0F, g = color[1] / 255.0F, bl = color[2] / 255.0F;
            float alpha = fade * (0.34F + h0 * 0.62F);
            // A wider dim shell and a narrow hot face make the rectangles read as emissive plates.
            Vec3 glow = normal.scale(0.012D + width * 0.004D);
            quad(out, m, a.subtract(glow), b.subtract(glow), cc.subtract(glow), d.subtract(glow),
                    r, g, bl, alpha * 0.18F);
            quad(out, m, a, b, cc, d, r, g, bl, alpha);
            Vec3 highlightA = c.add(right.scale(-0.78D)).add(vertical.scale(0.72D));
            Vec3 highlightB = c.add(right.scale(0.78D)).add(vertical.scale(0.72D));
            quad(out, m, highlightA, highlightB,
                    highlightB.add(up.scale(panelH * 0.07D)), highlightA.add(up.scale(panelH * 0.07D)),
                    0.88F, 0.98F, 1.0F, alpha * 0.78F);
            if ((i & 2) == 0) {
                Vec3 bubble = c.add(normal.scale(0.035D + h1 * 0.08D));
                smallDiamond(out, m, bubble, 0.018F + h3 * 0.035F,
                        0.34F, 0.92F, 1.0F, alpha * 0.78F);
            }
            if (i % 7 == 0) {
                // A second, smaller bubble layer keeps the data breakup lively without
                // broadcasting hundreds of server-side vanilla particles per target.
                Vec3 microBubble = c.add(tangent.scale((h2 - 0.5D) * panelW * 0.92D))
                        .add(up.scale((h1 - 0.5D) * panelH * 0.84D))
                        .add(normal.scale(0.055D + h0 * 0.04D));
                smallDiamond(out, m, microBubble, 0.012F + h1 * 0.018F,
                        0.76F, 0.96F, 1.0F, alpha * 0.66F);
            }
        }
        // The centre briefly flashes into a dense data core as the silhouette breaks apart.
        float core = (float)Math.sin(Math.PI * t) * 0.34F;
        if (core > 0.01F) drawOrb(out, m, origin, width * 0.38F, core, 2, e.seed ^ 0x5F3759DF);
    }


    /** A colossal digital-erasure tornado. All ribbons and plates are emitted into the current batch;
     * no falling-block or particle Entity is spawned, so visual scale does not multiply server ticking. */
    private static void drawDigitalTornado(BufferBuilder out, Matrix4f m, Effect e, float t, int quality) {
        float radius = Mth.clamp(e.scale, 12.0F, 110.0F);
        float height = Mth.clamp(e.rotation, 24.0F, 120.0F);
        float fadeIn = Mth.clamp(t * 8.0F, 0.0F, 1.0F);
        float fadeOut = Mth.clamp((1.0F - t) * 5.0F, 0.0F, 1.0F);
        float alpha = fadeIn * fadeOut;
        if (alpha <= 0.001F) return;
        Vec3 base = e.position.add(0.0D, -height * 0.5D, 0.0D);
        int ribbons = quality >= 3 ? 5 : quality == 2 ? 4 : 3;
        int steps = quality >= 3 ? 112 : quality == 2 ? 88 : 68;
        float[] cr = {0.10F, 0.05F, 0.76F, 0.44F, 0.10F};
        float[] cg = {0.92F, 0.42F, 0.18F, 0.20F, 0.96F};
        float[] cb = {1.00F, 1.00F, 1.00F, 1.00F, 0.78F};
        for (int strand = 0; strand < ribbons; strand++) {
            double phase = strand * Math.PI * 2.0D / ribbons + (e.seed & 1023) * 0.003D;
            Vec3 previousLeft = null, previousRight = null;
            for (int i = 0; i <= steps; i++) {
                float u = i / (float) steps;
                double angle = phase + u * Math.PI * (5.4D + strand * 0.18D) + t * (3.5D + strand * 0.21D);
                double taper = Math.pow(1.0D - u, 0.72D);
                double swell = 0.78D + 0.22D * Math.sin(u * Math.PI * 3.0D + phase);
                double r = radius * (0.045D + 0.955D * taper) * swell;
                double y = u * height;
                double wobble = Math.sin(u * 17.0D + phase * 2.0D + t * 9.0D) * (1.0D + u * 1.6D);
                Vec3 center = base.add(Math.cos(angle) * (r + wobble), y,
                        Math.sin(angle) * (r + wobble));
                Vec3 tangent = new Vec3(-Math.sin(angle), 0.12D + u * 0.18D, Math.cos(angle)).normalize();
                double halfWidth = (1.25D + strand * 0.19D) * (0.65D + 0.35D * Math.sin(u * Math.PI));
                Vec3 side = tangent.scale(halfWidth);
                Vec3 left = center.subtract(side);
                Vec3 right = center.add(side);
                if (previousLeft != null) {
                    float pulse = 0.62F + 0.38F * (float)Math.sin(u * 31.0D + phase + t * 12.0D);
                    float a = alpha * (0.24F + 0.23F * pulse);
                    quad(out, m, previousLeft, previousRight, right, left,
                            cr[strand], cg[strand], cb[strand], a);
                    // Thin hot edge, slightly offset from the translucent ribbon.
                    Vec3 edge = center.add(tangent.scale(halfWidth * 0.78D));
                    smallDiamond(out, m, edge, 0.16F + pulse * 0.12F,
                            0.52F + strand * 0.08F, 0.92F, 1.0F, alpha * 0.58F);
                }
                previousLeft = left;
                previousRight = right;
            }
        }
        // Digital plates ride the vortex surface in broken spirals; deterministic per cue to avoid flicker.
        int plates = quality >= 3 ? 176 : quality == 2 ? 144 : 112;
        int[][] palette = {{25,245,255},{50,112,255},{250,35,220},{155,55,255},{70,255,188},{225,85,255}};
        for (int i = 0; i < plates; i++) {
            float a0 = hash01(e.seed ^ 0x71A3, i * 17 + 3);
            float a1 = hash01(e.seed ^ 0x2B91, i * 29 + 5);
            float a2 = hash01(e.seed ^ 0x5C77, i * 43 + 11);
            float a3 = hash01(e.seed ^ 0x19D5, i * 61 + 19);
            double u = 0.04D + a1 * 0.91D;
            double angle = a0 * Math.PI * 2.0D + u * Math.PI * 5.8D + t * 3.1D;
            double r = radius * (0.045D + 0.955D * Math.pow(1.0D - u, 0.72D));
            Vec3 center = base.add(Math.cos(angle) * r, u * height,
                    Math.sin(angle) * r);
            Vec3 tangent = new Vec3(-Math.sin(angle), 0.06D, Math.cos(angle)).normalize();
            Vec3 up = new Vec3(0.0D, 1.0D, 0.0D);
            float w = 0.38F + a2 * 2.4F;
            float h = 0.8F + a3 * 4.6F;
            Vec3 side = tangent.scale(w), vertical = up.scale(h);
            Vec3 drift = new Vec3((a2 - 0.5D) * 1.6D, Math.sin(t * 6.0D + i) * 0.75D,
                    (a3 - 0.5D) * 1.6D);
            Vec3 c = center.add(drift);
            int[] color = palette[(i + (int)(t * 19.0F)) % palette.length];
            float ca = alpha * (0.30F + a0 * 0.56F);
            quad(out, m, c.subtract(side).subtract(vertical), c.add(side).subtract(vertical),
                    c.add(side).add(vertical), c.subtract(side).add(vertical),
                    color[0] / 255.0F, color[1] / 255.0F, color[2] / 255.0F, ca);
            if (i % 4 == 0) {
                smallDiamond(out, m, c.add(up.scale(h * 0.66D)), 0.12F + a3 * 0.22F,
                        0.36F, 0.94F, 1.0F, ca * 0.92F);
            }
        }
        // The dark eye gives the tornado a readable, terrifying center instead of a flat particle cone.
        float eyePulse = 0.5F + 0.5F * (float)Math.sin(t * 9.0F + (e.seed & 31));
        drawOrb(out, m, base.add(0.0D, height * 0.52D, 0.0D), radius * 0.105F,
                alpha * (0.12F + eyePulse * 0.18F), Math.max(1, Math.min(2, quality)), e.seed ^ 0x4F1BBCDC);
    }

    private static float hash01(int seed, int salt) {
        int x = seed ^ (salt * 0x9E3779B9);
        x ^= x >>> 16; x *= 0x7feb352d; x ^= x >>> 15; x *= 0x846ca68b; x ^= x >>> 16;
        return (x & 0x00ffffff) / 16777215.0f;
    }

    private static void smallDiamond(BufferBuilder out, Matrix4f m, Vec3 c, float size,
                                     float r, float g, float b, float a) {
        Vec3 top = c.add(0, size, 0), bottom = c.add(0, -size, 0);
        Vec3 left = c.add(-size * .48, 0, 0), right = c.add(size * .48, 0, 0);
        Vec3 front = c.add(0, 0, size * .48), back = c.add(0, 0, -size * .48);
        tri(out, m, top, left, front, r, g, b, a);
        tri(out, m, top, front, right, r, g, b, a);
        tri(out, m, top, right, back, r, g, b, a);
        tri(out, m, top, back, left, r, g, b, a);
        tri(out, m, bottom, front, left, r, g, b, a * .75f);
        tri(out, m, bottom, right, front, r, g, b, a * .75f);
        tri(out, m, bottom, back, right, r, g, b, a * .75f);
        tri(out, m, bottom, left, back, r, g, b, a * .75f);
    }

    private static void quad(BufferBuilder out, Matrix4f m, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
                             float r, float g, float bl, float alpha) {
        tri(out, m, a, b, c, r, g, bl, alpha);
        tri(out, m, a, c, d, r, g, bl, alpha);
    }

    private static void tri(BufferBuilder out, Matrix4f m, Vec3 a, Vec3 b, Vec3 c,
                            float r, float g, float bl, float alpha) {
        vertex(out, m, a, r, g, bl, alpha);
        vertex(out, m, b, r, g, bl, alpha);
        vertex(out, m, c, r, g, bl, alpha);
    }

    private static void vertex(BufferBuilder out, Matrix4f m, Vec3 p,
                               float r, float g, float b, float a) {
        out.vertex(m, (float)p.x, (float)p.y, (float)p.z)
                .color(r, g, b, Mth.clamp(a, 0.0f, 1.0f)).endVertex();
    }

    private static float easeOut(float t) { return 1.0f - t * t * (3.0f - 2.0f * t); }

    private record Effect(int type, Vec3 position, Vec3 end, float scale, float rotation,
                          int seed, long created, int life) {}
    private record TrailPoint(Vec3 position, long tick) {}
    private static final class Trail {
        private final ArrayDeque<TrailPoint> points = new ArrayDeque<>();
        private long lastSeen;
        private boolean cinematic;
    }
}
