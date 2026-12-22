package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.Camera;
import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.NamelessPrincessEntity;
import net.teramods.alicemod.entity.ReconstructedKinEntity;
import net.teramods.alicemod.client.vfx.VfxEngine;
import net.teramods.alicemod.client.vfx.VfxDefinitionManager;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Purpose-built mesh effects for the Nameless Princess and the Kin. Draw calls are batched,
 * geometry is client-only, and all entity/attack state arrives through normal entity sync.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class NamelessPrincessVfxRenderer {
    private static final ResourceLocation PRINCESS_TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/vfx/princess_energy.png");
    private static final ResourceLocation KIN_TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/vfx/kin_core.png");
    private static final RenderType PRINCESS_MATERIAL = RenderType.entityTranslucent(PRINCESS_TEXTURE);
    private static final RenderType KIN_MATERIAL = RenderType.entityTranslucent(KIN_TEXTURE);
    private static final Map<Integer, Integer> LAST_PRINCESS_ACTION = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> LAST_KIN_ACTION = new ConcurrentHashMap<>();
    private static final int MAX_PRINCESS_RENDER = 4;
    private static final int MAX_KIN_RENDER = 20;
    private static long lastKinPruneTick = -200L;
    private static volatile ShockwaveFrame screenShockwave = ShockwaveFrame.INACTIVE;
    private static volatile long screenShockwaveWorldTick = Long.MIN_VALUE;
    private static volatile long lastShockwaveCueCycle = Long.MIN_VALUE;

    private record ShockwaveFrame(boolean active, Vec3 center, double radius, double progress,
                                  double logicalTime, long cycle) {
        private static final ShockwaveFrame INACTIVE = new ShockwaveFrame(false, Vec3.ZERO, 0.0D, 0.0D, 0.0D, -1L);
    }

    /** A separate world-presence projection drives the sky even while the Princess model is hidden. */
    private record ApocalypseSkyFrame(boolean active, Vec3 center, double logicalTime, int phase, long clientTick) {
        private static final ApocalypseSkyFrame INACTIVE = new ApocalypseSkyFrame(false, Vec3.ZERO, 0.0D, 1, Long.MIN_VALUE);
    }
    private static volatile ApocalypseSkyFrame apocalypseSky = ApocalypseSkyFrame.INACTIVE;

    private NamelessPrincessVfxRenderer() {}

    /** Called from the Princess renderer after its GeckoLib model pass. */
    public static void renderVfx(NamelessPrincessEntity entity, float entityYaw, float partial,
                              PoseStack ignoredPose, MultiBufferSource buffers, int packedLight) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.gameRenderer == null) return;
        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        PoseStack pose = new PoseStack();
        pose.translate(entity.getX() - camera.x, entity.getY() - camera.y, entity.getZ() - camera.z);
        VertexConsumer vc = buffers.getBuffer(PRINCESS_MATERIAL);
        drawPrincess(entity, pose, vc, partial);
        triggerPrincessCue(entity);
    }

    @SubscribeEvent public static void renderKinWorld(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            clearCaches();
            return;
        }
        Vec3 camera = event.getCamera().getPosition();
        var kins = mc.level.getEntitiesOfClass(ReconstructedKinEntity.class,
                mc.player.getBoundingBox().inflate(112.0D), kin -> kin.isAlive() && kin.distanceToSqr(camera) < 112.0D * 112.0D);
        long now = VfxEngine.clientTick();
        if (now - lastKinPruneTick >= 200L) {
            Set<Integer> visibleIds = new HashSet<>();
            for (ReconstructedKinEntity kin : kins) visibleIds.add(kin.getId());
            LAST_KIN_ACTION.keySet().retainAll(visibleIds);
            lastKinPruneTick = now;
        }
        if (kins.isEmpty()) return;
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = buffers.getBuffer(KIN_MATERIAL);
        PoseStack pose = event.getPoseStack();
        for (int i = 0; i < Math.min(MAX_KIN_RENDER, kins.size()); i++) {
            ReconstructedKinEntity kin = kins.get(i);
            pose.pushPose();
            pose.translate(kin.getX() - camera.x, kin.getY() - camera.y, kin.getZ() - camera.z);
            drawKin(kin, pose, vc, event.getPartialTick());
            pose.popPose();
            triggerKinCue(kin);
        }
        buffers.endBatch(KIN_MATERIAL);
    }

    /**
     * Receives the compact actor projection from the server every tick. This is deliberately
     * independent of the model render: clients see the terminal sky during the full 20-second
     * arrival sequence and at the edge of the 512-block sovereign territory.
     */
    /**
     * ClientLevel's own sky queries use these transforms, so this changes the
     * actual vanilla sky/cloud/star colors rather than relying on an overlay mesh.
     */
    public static boolean isApocalypseSkyActive(net.minecraft.world.level.Level level) {
        if (level == null || level.isClientSide == false) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != level || mc.player == null) return false;
        ApocalypseSkyFrame frame = apocalypseSky;
        if (!frame.active() || frame.clientTick() == Long.MIN_VALUE) return false;
        long age = level.getGameTime() - frame.clientTick();
        return age >= 0L && age <= 8L
                && mc.player.distanceToSqr(frame.center()) <= 768.0D * 768.0D;
    }

    public static Vec3 applyApocalypseSkyColor(Vec3 vanilla, net.minecraft.world.level.Level level) {
        if (vanilla == null || !isApocalypseSkyActive(level)) return vanilla;
        ApocalypseSkyFrame frame = apocalypseSky;
        double time = frame.logicalTime();
        double phase = 1.0D + (frame.phase() - 1) * 0.18D;
        double pulse = 0.5D + 0.5D * Math.sin(time * 0.035D);
        // Suppress the normal blue daytime sky itself, leaving a near-black
        // violet canopy with a restrained blood-red undertone in later phases.
        // Recolour the game's real sky query: an ashen upper atmosphere with a dark blood-red horizon.
        double horizonPulse = 0.5D + 0.5D * Math.sin(time * 0.0045D);
        Vec3 terminal = new Vec3(0.105D + 0.045D * horizonPulse * phase,
                0.010D + 0.004D * (phase - 1.0D), 0.018D + 0.014D * pulse);
        double blend = Mth.clamp(0.82D + (phase - 1.0D) * 0.055D, 0.0D, 0.94D);
        return vanilla.lerp(terminal, blend);
    }

    public static Vec3 applyApocalypseCloudColor(Vec3 vanilla, net.minecraft.world.level.Level level) {
        if (vanilla == null || !isApocalypseSkyActive(level)) return vanilla;
        ApocalypseSkyFrame frame = apocalypseSky;
        double phase = 1.0D + (frame.phase() - 1) * 0.24D;
        double rolling = 0.5D + 0.5D * Math.sin(frame.logicalTime() * 0.006D);
        Vec3 terminalCloud = new Vec3(0.105D + 0.035D * rolling, 0.009D, 0.018D + 0.025D * phase);
        return vanilla.lerp(terminalCloud, 0.88D);
    }

    public static float applyApocalypseStarBrightness(float vanilla, net.minecraft.world.level.Level level) {
        if (!isApocalypseSkyActive(level)) return vanilla;
        ApocalypseSkyFrame frame = apocalypseSky;
        float phaseLift = (frame.phase() - 1) * 0.10F;
        return Mth.clamp(Math.max(vanilla, 0.46F + phaseLift), 0.0F, 0.92F);
    }

    /** Supplies a blood-red horizon band through the actual vanilla sunrise mesh. */
    public static float[] applyApocalypseSunriseColor(float[] vanilla,
                                                       net.minecraft.world.level.Level level) {
        if (!isApocalypseSkyActive(level)) return vanilla;
        ApocalypseSkyFrame frame = apocalypseSky;
        float pulse = 0.5F + 0.5F * Mth.sin((float)(frame.logicalTime() * 0.014D));
        float phase = 1.0F + (frame.phase() - 1) * 0.16F;
        return new float[]{
                Mth.clamp(0.32F + pulse * 0.18F * phase, 0.0F, 0.72F),
                0.006F + pulse * 0.004F,
                0.020F + pulse * 0.025F,
                0.54F + pulse * 0.16F
        };
    }

    public static void updateWorldState(Vec3 center, double logicalTime, int phase, long clientTick) {
        if (center == null || !Double.isFinite(center.x) || !Double.isFinite(center.y)
                || !Double.isFinite(center.z) || !Double.isFinite(logicalTime)) return;
        apocalypseSky = new ApocalypseSkyFrame(true, center, logicalTime,
                Mth.clamp(phase, 1, 3), clientTick);

        long wholeTick = Math.max(1L, (long)Math.floor(logicalTime));
        long actorTick = wholeTick - 1L;
        long cycleId = actorTick / 200L;
        double cycle = actorTick - Math.floor(actorTick / 200.0D) * 200.0D;
        if (cycle >= 0.0D && cycle <= 30.0D) {
            double progress = Mth.clamp(cycle / 30.0D, 0.0D, 1.0D);
            double eased = 1.0D - Math.pow(1.0D - progress, 2.25D);
            screenShockwave = new ShockwaveFrame(true, center.add(0.0D, 0.22D, 0.0D),
                    512.0D * eased, progress, logicalTime, cycleId);
        } else {
            screenShockwave = ShockwaveFrame.INACTIVE;
        }
        screenShockwaveWorldTick = clientTick;
    }

    /** No camera-space dome is drawn. Apocalypse appearance is applied to the vanilla sky queries by NamelessApocalypseSkyMixin. */
    @SubscribeEvent public static void renderApocalypseSky(RenderLevelStageEvent event) { /* intentionally no overlay */ }

    /** The vanilla sky remains visible below this translucent, turbulent terminal atmosphere. */
    private static void drawApocalypseDome(BufferBuilder b, Matrix4f m, double time, float power) {
        final int slices = 112;
        final int bands = 11;
        final double radius = 720.0D;
        for (int band = 0; band < bands; band++) {
            double e0 = 0.012D + band * (1.505D / bands);
            double e1 = 0.012D + (band + 1) * (1.505D / bands);
            double em = (e0 + e1) * 0.5D;
            float horizon = (float) Math.pow(1.0D - em / (Math.PI * 0.5D), 1.35D);
            float wave = (float) (0.82D + 0.18D * Math.sin(time * 0.006D + band * 0.7D));
            // The canopy itself swallows most vanilla daylight: near the horizon it
            // carries a dense blood-violet haze, while the zenith remains almost black.
            float alpha = (0.34F + horizon * 0.32F) * wave * power;
            float red = 0.012F + horizon * 0.105F;
            float green = 0.003F + horizon * 0.006F;
            float blue = 0.026F + horizon * 0.072F;
            for (int i = 0; i < slices; i++) {
                double a0 = i * Math.PI * 2.0D / slices;
                double a1 = (i + 1) * Math.PI * 2.0D / slices;
                double turbulence0 = 1.0D + 0.012D * Math.sin(a0 * 9.0D + time * 0.006D)
                        + 0.006D * Math.sin(a0 * 27.0D - time * 0.009D);
                double turbulence1 = 1.0D + 0.012D * Math.sin(a1 * 9.0D + time * 0.006D)
                        + 0.006D * Math.sin(a1 * 27.0D - time * 0.009D);
                Vec3 p0 = skyDomePoint(a0, e0, radius * turbulence0);
                Vec3 p1 = skyDomePoint(a1, e0, radius * turbulence1);
                Vec3 p2 = skyDomePoint(a1, e1, radius * turbulence1);
                Vec3 p3 = skyDomePoint(a0, e1, radius * turbulence0);
                float flare = (float) (0.8D + 0.2D * Math.sin(a0 * 5.0D + time * 0.014D + band));
                skyQuad(b, m, p0, p1, p2, p3, red * flare, green, blue * flare, alpha);
            }
        }
        // A low blood-red / violet seam gives the world a dying-sun silhouette.
        for (int i = 0; i < slices; i++) {
            double a0 = i * Math.PI * 2.0D / slices;
            double a1 = (i + 1) * Math.PI * 2.0D / slices;
            Vec3 low0 = skyDomePoint(a0, 0.004D, 718.0D);
            Vec3 low1 = skyDomePoint(a1, 0.004D, 718.0D);
            Vec3 high1 = skyDomePoint(a1, 0.075D + 0.012D * Math.sin(a1 * 8.0D + time * 0.012D), 716.0D);
            Vec3 high0 = skyDomePoint(a0, 0.075D + 0.012D * Math.sin(a0 * 8.0D + time * 0.012D), 716.0D);
            skyQuad(b, m, low0, low1, high1, high0, 0.72F, 0.018F, 0.19F, 0.36F * power);
        }
    }

    private static Vec3 skyDomePoint(double azimuth, double elevation, double radius) {
        double horizontal = Math.cos(elevation) * radius;
        return new Vec3(Math.cos(azimuth) * horizontal, Math.sin(elevation) * radius,
                Math.sin(azimuth) * horizontal);
    }

    /** Six colossal cloud fronts wind around a hollow overhead vortex. */
    private static void drawApocalypseCloudSpirals(BufferBuilder b, Matrix4f m, double time, float power) {
        int arms = 6;
        int segments = 76;
        for (int arm = 0; arm < arms; arm++) {
            Vec3 prior = null;
            for (int i = 0; i <= segments; i++) {
                double u = i / (double) segments;
                double angle = arm * Math.PI * 2.0D / arms + u * 7.2D + time * 0.0018D
                        + 0.06D * Math.sin(u * 13.0D + arm);
                double elevation = 0.19D + u * 0.92D + 0.055D * Math.sin(u * 18.0D - time * 0.004D + arm);
                elevation = Mth.clamp(elevation, 0.08D, 1.42D);
                Vec3 point = skyDomePoint(angle, elevation, 680.0D + 9.0D * Math.sin(u * 11.0D + arm));
                if (prior != null) {
                    float turbulence = (float) (0.5D + 0.5D * Math.sin(u * 21.0D - time * 0.012D + arm * 2.3D));
                    float width = (float) (1.3D + 2.6D * turbulence);
                    float alpha = (0.20F + 0.29F * turbulence) * power;
                    drawSkyRibbon(b, m, prior, point, width, 0.22F + turbulence * 0.24F,
                            0.018F, 0.34F + turbulence * 0.34F, alpha);
                    // A broad charcoal-violet outer lobe gives the cloud front a smoky body.
                    drawSkyRibbon(b, m, prior.scale(1.012D), point.scale(1.012D), width * 3.4D,
                            0.045F + turbulence * 0.05F, 0.006F, 0.14F + turbulence * 0.07F,
                            alpha * 0.58F);
                }
                prior = point;
            }
        }
    }

    /** A blackened sun surrounded by a violet corona and uneven red plasma rim. */
    private static void drawApocalypseEclipse(BufferBuilder b, Matrix4f m, double time, float power) {
        Vec3 normal = new Vec3(0.18D, 0.91D, -0.37D).normalize();
        Vec3 side = new Vec3(1.0D, 0.0D, 0.0D).cross(normal).normalize();
        Vec3 up = normal.cross(side).normalize();
        Vec3 center = normal.scale(365.0D);
        int segments = 64;
        double pulse = 1.0D + 0.018D * Math.sin(time * 0.026D);
        for (int i = 0; i < segments; i++) {
            double a0 = i * Math.PI * 2.0D / segments;
            double a1 = (i + 1) * Math.PI * 2.0D / segments;
            Vec3 p0 = center.add(side.scale(Math.cos(a0) * 25.0D * pulse)).add(up.scale(Math.sin(a0) * 25.0D * pulse));
            Vec3 p1 = center.add(side.scale(Math.cos(a1) * 25.0D * pulse)).add(up.scale(Math.sin(a1) * 25.0D * pulse));
            skyTriangle(b, m, center, p0, p1, 0.012F, 0.004F, 0.028F, 0.86F);
            double outer0 = 28.0D + 2.4D * Math.sin(a0 * 7.0D + time * 0.018D);
            double outer1 = 28.0D + 2.4D * Math.sin(a1 * 7.0D + time * 0.018D);
            Vec3 c0 = center.add(side.scale(Math.cos(a0) * outer0)).add(up.scale(Math.sin(a0) * outer0));
            Vec3 c1 = center.add(side.scale(Math.cos(a1) * outer1)).add(up.scale(Math.sin(a1) * outer1));
            skyQuad(b, m, p0, p1, c1, c0, 0.46F, 0.035F, 0.72F, 0.46F * power);
            double far0 = outer0 + 5.0D + 1.5D * Math.sin(a0 * 13.0D - time * 0.022D);
            double far1 = outer1 + 5.0D + 1.5D * Math.sin(a1 * 13.0D - time * 0.022D);
            Vec3 d0 = center.add(side.scale(Math.cos(a0) * far0)).add(up.scale(Math.sin(a0) * far0));
            Vec3 d1 = center.add(side.scale(Math.cos(a1) * far1)).add(up.scale(Math.sin(a1) * far1));
            skyQuad(b, m, c0, c1, d1, d0, 0.78F, 0.045F, 0.36F, 0.16F * power);
        }
    }

    /** Long cracks split the upper atmosphere; their jagged edges crawl independently. */
    private static void drawApocalypseSkyFractures(BufferBuilder b, Matrix4f m, double time, float power) {
        for (int crack = 0; crack < 9; crack++) {
            double azimuth = crack * Math.PI * 2.0D / 9.0D + 0.11D * Math.sin(time * 0.002D + crack);
            Vec3 previous = null;
            int segments = 34;
            for (int i = 0; i <= segments; i++) {
                double u = i / (double) segments;
                double a = azimuth + Math.sin(u * 18.0D + time * 0.018D + crack) * 0.018D;
                double elevation = 0.16D + u * 1.14D + 0.025D * Math.sin(u * 35.0D - time * 0.015D + crack * 3.0D);
                Vec3 point = skyDomePoint(a, elevation, 700.0D);
                if (previous != null) {
                    float flare = (float) (0.58D + 0.42D * Math.sin(u * 15.0D + time * 0.03D + crack));
                    drawSkyRibbon(b, m, previous, point, 0.30D + flare * 0.56D,
                            0.82F, 0.18F * flare, 1.0F, 0.39F * flare * power);
                    if (i % 6 == 0) {
                        Vec3 fork = point.add(Math.cos(a + 0.8D) * 3.4D, 2.2D, Math.sin(a + 0.8D) * 3.4D);
                        drawSkyRibbon(b, m, point, fork, 0.18D, 0.58F, 0.12F, 0.94F, 0.28F * power);
                    }
                }
                previous = point;
            }
        }
    }

    /** Irregular lightning flashes are sparse, branching and distant instead of constant particle spam. */
    private static void drawApocalypseLightning(BufferBuilder b, Matrix4f m, double time, float power) {
        double envelope = Math.sin(time * 0.113D + Math.sin(time * 0.017D) * 8.0D);
        double flash = Math.pow(Math.max(0.0D, envelope), 18.0D);
        if (flash < 0.06D) return;
        for (int bolt = 0; bolt < 4; bolt++) {
            double a = bolt * Math.PI * 0.5D + time * 0.0007D;
            Vec3 previous = skyDomePoint(a, 1.30D, 700.0D);
            for (int j = 1; j <= 13; j++) {
                double u = j / 13.0D;
                double jag = Math.sin(j * 8.17D + bolt * 3.1D + time * 0.071D);
                Vec3 next = skyDomePoint(a + jag * 0.05D * u, 1.30D - u * 1.12D,
                        700.0D - 18.0D * u + jag * 4.2D);
                drawSkyRibbon(b, m, previous, next, 0.16D + (1.0D - u) * 0.16D,
                        0.86F, 0.66F, 1.0F, (float) (flash * 0.84D) * power);
                previous = next;
            }
        }
    }

    /** Fine ash, ember and glass-like motes drift across the whole canopy. */
    private static void drawApocalypseAsh(BufferBuilder b, Matrix4f m, double time, float power) {
        long bucket = (long) Math.floor(time / 3.0D);
        for (int i = 0; i < 152; i++) {
            double h1 = skyNoise(i * 17L + bucket * 31L);
            double h2 = skyNoise(i * 43L + bucket * 17L + 91L);
            double h3 = skyNoise(i * 71L + bucket * 13L + 307L);
            double azimuth = h1 * Math.PI * 2.0D + time * (0.0003D + h3 * 0.0005D);
            double elevation = 0.08D + h2 * 1.31D;
            Vec3 center = skyDomePoint(azimuth, elevation, 420.0D + h3 * 300.0D);
            Vec3 side = new Vec3(-Math.sin(azimuth), 0.0D, Math.cos(azimuth)).scale(0.22D + h3 * 0.52D);
            Vec3 up = new Vec3(0.0D, 0.18D + h2 * 0.24D, 0.0D);
            float alpha = (float) (0.12D + h3 * 0.42D) * power;
            float red = h1 > 0.78D ? 1.0F : 0.48F;
            float green = h1 > 0.78D ? 0.22F : 0.10F;
            skyQuad(b, m, center.subtract(side).subtract(up), center.add(side).subtract(up),
                    center.add(side).add(up), center.subtract(side).add(up), red, green, 0.88F, alpha);
        }
    }

    private static double skyNoise(long value) {
        double n = Math.sin(value * 12.9898D + 78.233D) * 43758.5453D;
        return n - Math.floor(n);
    }

    private static void drawSkyRibbon(BufferBuilder b, Matrix4f m, Vec3 a, Vec3 c, double width,
                                      float red, float green, float blue, float alpha) {
        Vec3 direction = c.subtract(a);
        if (direction.lengthSqr() < 1.0E-7D) return;
        Vec3 radial = a.add(c).scale(0.5D).normalize();
        Vec3 side = direction.cross(radial);
        if (side.lengthSqr() < 1.0E-7D) side = direction.cross(new Vec3(0.0D, 1.0D, 0.0D));
        side = side.normalize().scale(width);
        skyQuad(b, m, a.subtract(side), a.add(side), c.add(side), c.subtract(side), red, green, blue, alpha);
    }

    private static void skyQuad(BufferBuilder b, Matrix4f m, Vec3 a, Vec3 c, Vec3 d, Vec3 e,
                                float red, float green, float blue, float alpha) {
        skyVertex(b, m, a, red, green, blue, alpha);
        skyVertex(b, m, c, red, green, blue, alpha);
        skyVertex(b, m, d, red, green, blue, alpha);
        skyVertex(b, m, e, red, green, blue, alpha);
    }

    private static void skyTriangle(BufferBuilder b, Matrix4f m, Vec3 a, Vec3 c, Vec3 d,
                                    float red, float green, float blue, float alpha) {
        skyVertex(b, m, a, red, green, blue, alpha);
        skyVertex(b, m, c, red, green, blue, alpha);
        skyVertex(b, m, d, red, green, blue, alpha);
        // The sky pass batches QUADS; a repeated first vertex makes this a degenerate fourth edge.
        skyVertex(b, m, a, red, green, blue, alpha);
    }

    private static void skyVertex(BufferBuilder b, Matrix4f m, Vec3 p,
                                 float red, float green, float blue, float alpha) {
        b.vertex(m, (float) p.x, (float) p.y, (float) p.z)
                .color(clampColor(red), clampColor(green), clampColor(blue), clampColor(alpha))
                .endVertex();
    }

    public static void clearCaches() {
        LAST_KIN_ACTION.clear();
        LAST_PRINCESS_ACTION.clear();
        lastKinPruneTick = -200L;
        screenShockwave = ShockwaveFrame.INACTIVE;
        screenShockwaveWorldTick = Long.MIN_VALUE;
        lastShockwaveCueCycle = Long.MIN_VALUE;
        apocalypseSky = ApocalypseSkyFrame.INACTIVE;
    }

    private static void drawPrincess(NamelessPrincessEntity entity, PoseStack pose, VertexConsumer vc, float partial) {
        float time = entity.tickCount + partial;
        int action = entity.getAction();
        Vec3 aim = entity.getAimDirection().normalize();
        Vec3 origin = new Vec3(0.0D, 2.25D, 0.0D);
        Vec3 muzzle = origin.add(aim.scale(1.65D));
        // The base sovereign aura is made of offset, independently animated fields rather than one transparent sphere.
        drawOrb(pose, vc, new Vec3(0, 1.55D, 0), 2.65D + 0.12D * Math.sin(time * 0.08D), time, 0.24F, 0);
        float phasePower = 1.0F + Math.max(0, entity.getPhase() - 1) * 0.24F;
        drawGlyphRing(pose, vc, new Vec3(0, 1.25D, 0), 5.2D * phasePower, time * 0.013D, 18, 0.30F, 0);
        drawGlyphRing(pose, vc, new Vec3(0, 3.2D, 0), 3.6D * phasePower, -time * 0.019D, 12, 0.22F, 1);
        if (entity.getPhase() >= 2) {
            drawGlyphRing(pose, vc, new Vec3(0, 2.15D, 0), 7.4D * phasePower, time * 0.008D, 28, 0.16F, 2);
        }
        updateAndDrawWorldShockwave(entity, pose, vc, time);
        switch (action) {
            case NamelessPrincessEntity.ACTION_RIFT_CHARGE -> {
                float grow = Mth.clamp((entity.getActionTicks() + partial) / 54.0F, 0.0F, 1.0F);
                Vec3 center = muzzle.add(aim.scale(1.2D));
                drawOrb(pose, vc, center, 1.8D + grow * 3.8D, time * 0.09D, 0.74F + grow * 0.18F, 1);
                drawRiftAperture(pose, vc, center, aim, 2.2D + grow * 2.8D, time, 0.84F);
                drawFilamentLashes(pose, vc, center, aim, 7.0D + grow * 4.0D, time, grow);
            }
            case NamelessPrincessEntity.ACTION_RIFT_BEAM -> {
                double length = 220.0D;
                Vec3 end = muzzle.add(aim.scale(length));
                float fade = Mth.clamp(Math.min((entity.getActionTicks() + partial) / 4.0F,
                        (200.0F - entity.getActionTicks() - partial) / 6.0F), 0.0F, 1.0F);
                drawSpatialPlasma(pose, vc, muzzle, end, time, fade);
                drawOrb(pose, vc, end, 12.0D + Math.sin(time * 0.17D) * 1.5D, time * 0.04D, fade, 2);
                drawGlyphRingFacing(pose, vc, end, aim, 14.0D, time * 0.02D, 22, fade);
            }
            case NamelessPrincessEntity.ACTION_VOID_FALL -> {
                Vec3 center = muzzle.add(aim.scale(17.0D));
                drawShatterRift(pose, vc, center, 10.0D, time, Mth.clamp(entity.getActionTicks() / 40.0F, 0, 1));
            }
            case NamelessPrincessEntity.ACTION_ELEMENTAL_CIRCLES -> {
                float p = entity.getActionTicks() / 142.0F;
                for (int i = 0; i < 4; i++) {
                    Vec3 center = new Vec3(Math.cos(time * 0.017D + i * Math.PI * 0.5D) * (4.5D + i * 1.2D),
                            1.5D + i * 0.58D, Math.sin(time * 0.017D + i * Math.PI * 0.5D) * (4.5D + i * 1.2D));
                    drawGlyphRing(pose, vc, center, 2.8D + p * 1.4D, time * (i % 2 == 0 ? 0.045D : -0.038D), 14 + i * 2, 0.74F, i);
                }
            }
            case NamelessPrincessEntity.ACTION_DANMAKU -> {
                for (int lane = 0; lane < 4; lane++) {
                    double a = time * 0.055D + lane * Math.PI * 0.5D;
                    Vec3 center = new Vec3(Math.cos(a) * 4.3D, 2.0D + Math.sin(a * 1.7D) * 1.2D, Math.sin(a) * 4.3D);
                    drawGlyphRing(pose, vc, center, 2.25D, -a, 10, 0.55F, lane);
                }
            }
            case NamelessPrincessEntity.ACTION_METEOR -> {
                for (int i = 0; i < 5; i++) {
                    double a = time * 0.025D + i * Math.PI * 0.4D;
                    Vec3 center = new Vec3(Math.cos(a) * (6 + i * 1.3D), 9.0D + i * 1.1D, Math.sin(a) * (6 + i * 1.3D));
                    drawOrb(pose, vc, center, 1.3D + i * 0.2D, time * 0.07D + i, 0.75F, i);
                    drawGlyphRing(pose, vc, center, 2.3D, -time * 0.035D + i, 8, 0.5F, i);
                }
            }
            case NamelessPrincessEntity.ACTION_TELEPORT -> {
                float p = Math.min(1.0F, entity.getActionTicks() / 28.0F);
                drawShatterRift(pose, vc, origin, 5.5D + p * 4.0D, time, p);
                drawGlyphRing(pose, vc, new Vec3(0, 1.5D, 0), 4.4D + p * 2.2D, time * 0.12D, 16, 0.8F, 2);
            }
            case NamelessPrincessEntity.ACTION_RECONSTRUCTION -> {
                float p = Math.min(1.0F, entity.getActionTicks() / 36.0F);
                drawGlyphRing(pose, vc, new Vec3(0, -0.6D, 0), 8.0D + p * 8.0D, time * 0.025D, 32, 0.74F, 3);
                drawGlyphRing(pose, vc, new Vec3(0, -0.15D, 0), 4.0D + p * 5.0D, -time * 0.041D, 24, 0.62F, 1);
                drawOrb(pose, vc, new Vec3(0, 2.0D, 0), 4.1D + p * 1.2D, time * 0.045D, 0.4F, 3);
            }
            case NamelessPrincessEntity.ACTION_VOID_CASCADE -> {
                float p = Mth.clamp(entity.getActionTicks() / 50.0F, 0.0F, 1.0F);
                drawGlyphRing(pose, vc, new Vec3(0, 16.0D, 0), 5.0D + p * 5.5D, time * 0.018D, 18, 0.72F, 2);
                for (int i = 0; i < 9; i++) {
                    double a = i * Math.PI * 2.0D / 9.0D + time * 0.011D;
                    Vec3 top = new Vec3(Math.cos(a) * (7.0D + (i % 3) * 2.0D), 21.0D + (i % 4) * 2.0D, Math.sin(a) * (7.0D + (i % 3) * 2.0D));
                    Vec3 bottom = new Vec3(Math.cos(a) * 1.8D, 1.0D, Math.sin(a) * 1.8D);
                    drawSpatialPlasma(pose, vc, top, bottom, time + i * 0.7D, 0.42F + p * 0.45F);
                }
            }
            case NamelessPrincessEntity.ACTION_GRAVITY_WELL -> {
                float p = Mth.clamp(entity.getActionTicks() / 58.0F, 0.0F, 1.0F);
                Vec3 core = new Vec3(0.0D, 1.25D, 0.0D);
                drawOrb(pose, vc, core, 3.1D + p * 1.3D, time * 0.035D, 0.72F, 3);
                for (int i = 0; i < 5; i++) {
                    double a = time * (0.025D + i * 0.003D) + i * Math.PI * 0.4D;
                    Vec3 start = new Vec3(Math.cos(a) * (13.0D - p * 6.0D), 0.5D + Math.sin(a * 1.4D) * 7.0D,
                            Math.sin(a) * (13.0D - p * 6.0D));
                    drawSpatialPlasma(pose, vc, start, core, time + i, 0.46F);
                }
                drawGlyphRingFacing(pose, vc, core, new Vec3(0.0D, 1.0D, 0.0D), 9.0D - p * 2.0D, -time * 0.045D, 24, 0.62F);
            }
            case NamelessPrincessEntity.ACTION_NULL_LATTICE -> {
                float p = Mth.clamp(entity.getActionTicks() / 60.0F, 0.0F, 1.0F);
                for (int i = 0; i < 3; i++) {
                    double a = time * (i % 2 == 0 ? 0.021D : -0.018D) + i * Math.PI / 3.0D;
                    Vec3 center = new Vec3(Math.cos(a) * 2.0D, 1.6D + i * 1.7D, Math.sin(a) * 2.0D);
                    drawGlyphRingFacing(pose, vc, center, new Vec3(Math.cos(a), 0.35D, Math.sin(a)), 8.0D + p * 3.0D,
                            a, 22 + i * 4, 0.62F - i * 0.08F);
                }
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4.0D + time * 0.013D;
                    Vec3 from = new Vec3(Math.cos(a) * 11.0D, -1.0D, Math.sin(a) * 11.0D);
                    Vec3 to = new Vec3(Math.cos(a + 0.8D) * 6.0D, 8.5D, Math.sin(a + 0.8D) * 6.0D);
                    drawSpatialPlasma(pose, vc, from, to, time + i * 0.2D, 0.48F);
                }
            }
            default -> { }
        }
    }

    /**
     * The old constant outward annihilation dressing is replaced by one world-scale pulse
     * every 200 Actor ticks (10 seconds). Terrain erosion itself remains server-authoritative
     * and continuous; this is the large visual pressure front.
     */
    private static void updateAndDrawWorldShockwave(NamelessPrincessEntity entity, PoseStack pose,
                                                     VertexConsumer vc, double logicalTime) {
        // The server packs logicalAge modulo 10,000 to keep the particle payload compact.
        // Ten thousand is exactly fifty 200-tick periods, so this cycle remains seamless
        // across the packed-age wrap instead of pausing every 500 seconds.
        long cycle = (long) Math.floor(logicalTime % 200.0D);
        if (cycle < 0L || cycle > 30L) {
            screenShockwave = ShockwaveFrame.INACTIVE;
            screenShockwaveWorldTick = Long.MIN_VALUE;
            return;
        }
        double progress = Mth.clamp((cycle + (logicalTime - Math.floor(logicalTime))) / 30.0D, 0.0D, 1.0D);
        double eased = 1.0D - Math.pow(1.0D - progress, 2.25D);
        double radius = 512.0D * eased;
        Vec3 center = new Vec3(entity.getX(), entity.getY() + 0.22D, entity.getZ());
        long cycleId = (long) Math.floor(logicalTime / 200.0D);
        screenShockwave = new ShockwaveFrame(true, center, radius, progress, logicalTime, cycleId);
        screenShockwaveWorldTick = entity.level().getGameTime();
        if (cycle <= 2L && cycleId != lastShockwaveCueCycle) {
            lastShockwaveCueCycle = cycleId;
            VfxEngine.play("princess_world_shockwave", center, center, 12.0F,
                    (int) Math.floorMod(cycleId, Integer.MAX_VALUE), entity.getId());
        }
        drawWorldShockwaveMesh(pose, vc, radius, logicalTime, (float) (1.0D - progress * 0.28D));
    }

    /** Irregular, layered pressure-shell mesh with a hot inner edge, turbulent lobes and radial tears. */
    private static void drawWorldShockwaveMesh(PoseStack pose, VertexConsumer vc, double radius,
                                                double time, float brightness) {
        if (radius < 0.8D) return;
        final int segments = 192;
        Vec3 center = new Vec3(0.0D, 0.26D, 0.0D);
        double pulse = 1.0D + 0.035D * Math.sin(time * 0.42D);
        for (int layer = 0; layer < 4; layer++) {
            double offset = switch (layer) { case 0 -> -2.3D; case 1 -> -0.55D; case 2 -> 0.58D; default -> 2.7D; };
            double width = switch (layer) { case 0 -> 1.55D; case 1 -> 0.64D; case 2 -> 0.34D; default -> 0.72D; };
            float alpha = switch (layer) { case 0 -> 0.19F; case 1 -> 0.72F; case 2 -> 0.92F; default -> 0.28F; };
            float red = layer == 2 ? 1.0F : 0.62F + layer * 0.075F;
            float green = layer == 2 ? 0.78F : 0.12F + layer * 0.045F;
            float blue = layer == 2 ? 1.0F : 0.94F;
            for (int i = 0; i < segments; i++) {
                double a0 = i * Math.PI * 2.0D / segments;
                double a1 = (i + 1) * Math.PI * 2.0D / segments;
                double noise0 = 1.0D + 0.030D * Math.sin(a0 * 11.0D + time * 0.31D)
                        + 0.018D * Math.sin(a0 * 27.0D - time * 0.21D)
                        + 0.010D * Math.cos(a0 * 43.0D + time * 0.17D);
                double noise1 = 1.0D + 0.030D * Math.sin(a1 * 11.0D + time * 0.31D)
                        + 0.018D * Math.sin(a1 * 27.0D - time * 0.21D)
                        + 0.010D * Math.cos(a1 * 43.0D + time * 0.17D);
                double r0 = Math.max(0.1D, (radius + offset) * pulse * noise0);
                double r1 = Math.max(0.1D, (radius + offset) * pulse * noise1);
                double y0 = center.y + Math.sin(a0 * 7.0D + time * 0.13D) * (0.48D + radius * 0.012D)
                        + Math.sin(a0 * 19.0D - time * 0.19D) * 0.20D;
                double y1 = center.y + Math.sin(a1 * 7.0D + time * 0.13D) * (0.48D + radius * 0.012D)
                        + Math.sin(a1 * 19.0D - time * 0.19D) * 0.20D;
                Vec3 outer0 = center.add(Math.cos(a0) * (r0 + width), y0 + 0.13D, Math.sin(a0) * (r0 + width));
                Vec3 outer1 = center.add(Math.cos(a1) * (r1 + width), y1 + 0.13D, Math.sin(a1) * (r1 + width));
                Vec3 inner1 = center.add(Math.cos(a1) * Math.max(0.0D, r1 - width), y1 - 0.13D, Math.sin(a1) * Math.max(0.0D, r1 - width));
                Vec3 inner0 = center.add(Math.cos(a0) * Math.max(0.0D, r0 - width), y0 - 0.13D, Math.sin(a0) * Math.max(0.0D, r0 - width));
                float flare = (float) (0.74D + 0.26D * Math.sin(a0 * 9.0D + time * 0.37D));
                quad(pose, vc, outer0, outer1, inner1, inner0,
                        red * flare, green * flare, blue, alpha * brightness,
                        0, 0, 1, 0, 1, 1, 0, 1, new Vec3(0, 1, 0));
            }
        }

        // Lightning-like radial tears travel in the same expanding plane, but each has its own phase.
        int lances = 28;
        for (int i = 0; i < lances; i++) {
            double angle = i * Math.PI * 2.0D / lances + time * (i % 2 == 0 ? 0.008D : -0.006D);
            double reach = radius * (0.68D + 0.22D * Math.sin(i * 7.17D + time * 0.16D));
            Vec3 prior = center.add(Math.cos(angle) * (reach * 0.72D), 0.12D, Math.sin(angle) * (reach * 0.72D));
            for (int j = 1; j <= 5; j++) {
                double t = j / 5.0D;
                double side = Math.sin(t * Math.PI * 2.2D + time * 0.25D + i) * (0.25D + t * 0.48D);
                Vec3 point = center.add(Math.cos(angle) * (reach * (0.72D + t * 0.28D)) - Math.sin(angle) * side,
                        0.10D + Math.sin(t * 4.2D + i + time * 0.1D) * 0.52D,
                        Math.sin(angle) * (reach * (0.72D + t * 0.28D)) + Math.cos(angle) * side);
                drawRibbon(pose, vc, prior, point, 0.075D + 0.035D * (1.0D - t),
                        0.82F, 0.32F, 1.0F, 0.78F * brightness);
                prior = point;
            }
        }
    }

    /** Screen-space refraction illusion: a brief violet flash, split-color rings and a rolling vignette. */
    @SubscribeEvent
    public static void renderShockwaveOverlay(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.CROSSHAIR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        ShockwaveFrame frame = screenShockwave;
        if (!frame.active() || screenShockwaveWorldTick == Long.MIN_VALUE
                || mc.level.getGameTime() - screenShockwaveWorldTick > 1L) return;
        double playerDistance = mc.player.position().distanceTo(frame.center());
        if (playerDistance > 292.0D) return;
        double frontDistance = Math.abs(playerDistance - frame.radius());
        double front = Mth.clamp(1.0D - frontDistance / 13.5D, 0.0D, 1.0D);
        double startFlash = Math.max(0.0D, 1.0D - frame.logicalTime() % 200.0D / 3.8D);
        double intensity = Math.max(front * 0.82D, startFlash * 0.32D) * (1.0D - frame.progress() * 0.18D);
        if (intensity < 0.025D) return;

        var graphics = event.getGuiGraphics();
        int width = mc.getWindow().getGuiScaledWidth();
        int height = mc.getWindow().getGuiScaledHeight();
        int alpha = Mth.clamp((int) (intensity * 42.0D), 0, 48);
        graphics.fill(0, 0, width, height, (alpha << 24) | 0x3B075F);

        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 relative = frame.center().subtract(camera.getPosition());
        double depth = relative.dot(new Vec3(camera.getLookVector().x(), camera.getLookVector().y(), camera.getLookVector().z()));
        double centerX = width * 0.5D;
        double centerY = height * 0.5D;
        if (depth > 0.05D) {
            Vec3 left = new Vec3(camera.getLeftVector().x(), camera.getLeftVector().y(), camera.getLeftVector().z());
            Vec3 up = new Vec3(camera.getUpVector().x(), camera.getUpVector().y(), camera.getUpVector().z());
            double fov = Mth.clamp(mc.options.fov().get(), 30, 110) * Math.PI / 180.0D;
            double focal = height / (2.0D * Math.tan(fov * 0.5D));
            centerX -= relative.dot(left) / depth * focal;
            centerY -= relative.dot(up) / depth * focal;
        }
        float ringBase = (float) (Math.min(width, height) * (0.10D + frame.progress() * 0.09D));
        Matrix4f matrix = graphics.pose().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        drawHudRippleRing(builder, matrix, (float) centerX - 2.2F, (float) centerY, ringBase * 1.12F,
                1.7F + (float) intensity * 2.2F, 0.66F, 0.16F, 1.0F, (float) intensity * 0.42F, frame.logicalTime());
        drawHudRippleRing(builder, matrix, (float) centerX + 1.6F, (float) centerY, ringBase,
                0.9F, 0.95F, 0.68F, 1.0F, (float) intensity * 0.66F, frame.logicalTime() + 11.0D);
        drawHudRippleRing(builder, matrix, (float) centerX, (float) centerY, ringBase * 0.78F,
                0.6F, 0.28F, 0.06F, 1.0F, (float) intensity * 0.34F, frame.logicalTime() + 23.0D);
        BufferUploader.drawWithShader(builder.end());
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    private static void drawHudRippleRing(BufferBuilder out, Matrix4f matrix, float cx, float cy,
                                           float radius, float thickness, float red, float green,
                                           float blue, float alpha, double time) {
        int segments = 96;
        for (int i = 0; i < segments; i++) {
            double a0 = i * Math.PI * 2.0D / segments;
            double a1 = (i + 1) * Math.PI * 2.0D / segments;
            double n0 = 1.0D + 0.018D * Math.sin(a0 * 9.0D + time * 0.22D) + 0.009D * Math.sin(a0 * 23.0D - time * 0.31D);
            double n1 = 1.0D + 0.018D * Math.sin(a1 * 9.0D + time * 0.22D) + 0.009D * Math.sin(a1 * 23.0D - time * 0.31D);
            float outer0x = cx + (float) Math.cos(a0) * (radius * (float) n0 + thickness);
            float outer0y = cy + (float) Math.sin(a0) * (radius * (float) n0 + thickness);
            float outer1x = cx + (float) Math.cos(a1) * (radius * (float) n1 + thickness);
            float outer1y = cy + (float) Math.sin(a1) * (radius * (float) n1 + thickness);
            float inner0x = cx + (float) Math.cos(a0) * (radius * (float) n0 - thickness);
            float inner0y = cy + (float) Math.sin(a0) * (radius * (float) n0 - thickness);
            float inner1x = cx + (float) Math.cos(a1) * (radius * (float) n1 - thickness);
            float inner1y = cy + (float) Math.sin(a1) * (radius * (float) n1 - thickness);
            float flare = (float) (0.72D + 0.28D * Math.sin(a0 * 7.0D + time * 0.34D));
            hudVertex(out, matrix, outer0x, outer0y, red * flare, green * flare, blue, alpha);
            hudVertex(out, matrix, outer1x, outer1y, red * flare, green * flare, blue, alpha);
            hudVertex(out, matrix, inner1x, inner1y, red, green, blue, alpha * 0.76F);
            hudVertex(out, matrix, outer0x, outer0y, red * flare, green * flare, blue, alpha);
            hudVertex(out, matrix, inner1x, inner1y, red, green, blue, alpha * 0.76F);
            hudVertex(out, matrix, inner0x, inner0y, red, green, blue, alpha * 0.76F);
        }
    }

    private static void hudVertex(BufferBuilder out, Matrix4f matrix, float x, float y,
                                  float red, float green, float blue, float alpha) {
        out.vertex(matrix, x, y, 0.0F).color(clampColor(red), clampColor(green), clampColor(blue), clampColor(alpha)).endVertex();
    }

    private static void drawKin(ReconstructedKinEntity kin, PoseStack pose, VertexConsumer vc, float partial) {
        float time = kin.tickCount + partial;
        int action = kin.getAction();
        Vec3 core = new Vec3(0, 1.18D, 0);
        if (action == ReconstructedKinEntity.ACTION_BURROW) {
            drawGroundRipple(pose, vc, new Vec3(0, 0.08D, 0), 3.2D + Math.sin(time * 0.3D) * 0.6D, time, 0.62F);
            return;
        }
        float pulse = 0.86F + 0.14F * (float) Math.sin(time * 0.29D);
        drawOrb(pose, vc, core, 1.4D * pulse, time * 0.07D, 0.95F, 5);
        drawOrb(pose, vc, core, 0.76D * pulse, -time * 0.11D, 0.92F, 6);
        drawGlyphRing(pose, vc, core, 1.9D, time * 0.047D, 14, 0.68F, 6);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI * 2.0D * i / 8.0D;
            double wave = Math.sin(time * 0.14D + i * 1.31D);
            Vec3 root = core.add(Math.cos(a) * 0.75D, (i % 3 - 1) * 0.16D, Math.sin(a) * 0.75D);
            Vec3 tip = core.add(Math.cos(a + wave * 0.14D) * (2.4D + 0.45D * wave),
                    0.25D + Math.sin(time * 0.09D + i * 2.0D) * 1.3D,
                    Math.sin(a + wave * 0.14D) * (2.4D + 0.45D * wave));
            drawTendril(pose, vc, root, tip, time, i, action == ReconstructedKinEntity.ACTION_TENTACLE_BIND ? 0.18F : 0.11F);
        }
        if (action == ReconstructedKinEntity.ACTION_CORE_BEAM) {
            Vec3 direction = directionFromYawPitch(kin.getAimYaw(), kin.getAimPitch());
            Vec3 muzzle = core.add(direction.scale(0.85D));
            drawOrb(pose, vc, muzzle, 1.7D + Math.sin(time * 0.4D) * 0.35D, time * 0.16D, 0.95F, 6);
            drawSpatialPlasma(pose, vc, muzzle, muzzle.add(direction.scale(34.0D)), time * 1.4D, 0.85F);
        }
        if (action == ReconstructedKinEntity.ACTION_TRANSFORM) {
            drawGlyphRing(pose, vc, core, 2.3D + Math.sin(time * 0.16D) * 0.5D, time * 0.08D, 12, 0.75F, 3);
        }
    }

    private static void triggerPrincessCue(NamelessPrincessEntity entity) {
        int action = entity.getAction();
        Integer previous = LAST_PRINCESS_ACTION.put(entity.getId(), action);
        if (previous != null && previous == action) return;
        Vec3 p = entity.position().add(0, 1.4D, 0);
        Vec3 end = p.add(entity.getAimDirection().scale(action == NamelessPrincessEntity.ACTION_RIFT_BEAM ? 220.0D : 14.0D));
        switch (action) {
            case NamelessPrincessEntity.ACTION_RIFT_CHARGE -> VfxEngine.play("princess_rift_charge", p, end, 7.5F, 0, entity.getId());
            case NamelessPrincessEntity.ACTION_RIFT_BEAM -> VfxEngine.play("princess_rift_discharge", p, end, 10.0F, 0, entity.getId());
            case NamelessPrincessEntity.ACTION_VOID_FALL -> VfxEngine.play("princess_void_fracture", p, p.add(0, -6, 0), 11.0F, 0, entity.getId());
            case NamelessPrincessEntity.ACTION_ELEMENTAL_CIRCLES -> VfxEngine.play("princess_elemental_wheel", p, end, 9.5F, 0, entity.getId());
            case NamelessPrincessEntity.ACTION_DANMAKU -> VfxEngine.play("princess_danmaku", p, end, 8.0F, 0, entity.getId());
            case NamelessPrincessEntity.ACTION_METEOR -> VfxEngine.play("princess_meteor", p, end, 10.0F, 0, entity.getId());
            case NamelessPrincessEntity.ACTION_TELEPORT -> VfxEngine.play("princess_spatial_fold", p, p, 8.0F, 0, entity.getId());
            case NamelessPrincessEntity.ACTION_RECONSTRUCTION -> VfxEngine.play("princess_reconstruction", p, p, 12.0F, 0, entity.getId());
            default -> { }
        }
    }

    private static void triggerKinCue(ReconstructedKinEntity kin) {
        int action = kin.getAction();
        Integer previous = LAST_KIN_ACTION.put(kin.getId(), action);
        if (previous != null && previous == action) return;
        Vec3 p = kin.position().add(0, 1.0D, 0);
        if (action == ReconstructedKinEntity.ACTION_TRANSFORM) VfxEngine.play("kin_reconstruction", p, p, 2.4F, 0, kin.getId());
        else if (action == ReconstructedKinEntity.ACTION_TENTACLE_BIND) VfxEngine.play("kin_tentacle_burst", p, p, 3.2F, 0, kin.getId());
        else if (action == ReconstructedKinEntity.ACTION_CORE_BEAM) VfxEngine.play("kin_core_charge", p, p.add(kin.getLookAngle().scale(32.0D)), 3.5F, 0, kin.getId());
    }

    private static void drawSpatialPlasma(PoseStack pose, VertexConsumer vc, Vec3 start, Vec3 end, double time, float fade) {
        Vec3 axis = end.subtract(start);
        double length = axis.length();
        if (length < 0.001D) return;
        Vec3 dir = axis.scale(1.0D / length);
        Vec3 side = perpendicular(dir);
        Vec3 up = dir.cross(side).normalize();
        int slices = Math.min(72, Math.max(28, (int) (length * 0.42D)));
        int sides = 22;
        for (int i = 0; i < slices; i++) {
            double t0 = i / (double) slices;
            double t1 = (i + 1) / (double) slices;
            Vec3 c0 = start.lerp(end, t0), c1 = start.lerp(end, t1);
            double envelope0 = 0.74D + 0.22D * Math.sin(t0 * 19.0D + time * 0.07D);
            double envelope1 = 0.74D + 0.22D * Math.sin(t1 * 19.0D + time * 0.07D);
            for (int j = 0; j < sides; j++) {
                double a0 = j * Math.PI * 2.0D / sides, a1 = (j + 1) * Math.PI * 2.0D / sides;
                double r00 = (4.4D + 2.2D * Math.sin(t0 * 11.0D + time * 0.13D)) * envelope0 * plasmaLobe(t0, a0, time);
                double r01 = (4.4D + 2.2D * Math.sin(t0 * 11.0D + time * 0.13D)) * envelope0 * plasmaLobe(t0, a1, time);
                double r10 = (4.4D + 2.2D * Math.sin(t1 * 11.0D + time * 0.13D)) * envelope1 * plasmaLobe(t1, a0, time);
                double r11 = (4.4D + 2.2D * Math.sin(t1 * 11.0D + time * 0.13D)) * envelope1 * plasmaLobe(t1, a1, time);
                Vec3 p00 = c0.add(side.scale(Math.cos(a0) * r00)).add(up.scale(Math.sin(a0) * r00));
                Vec3 p01 = c0.add(side.scale(Math.cos(a1) * r01)).add(up.scale(Math.sin(a1) * r01));
                Vec3 p11 = c1.add(side.scale(Math.cos(a1) * r11)).add(up.scale(Math.sin(a1) * r11));
                Vec3 p10 = c1.add(side.scale(Math.cos(a0) * r10)).add(up.scale(Math.sin(a0) * r10));
                float heat = (float) (0.5D + 0.5D * Math.sin(a0 * 4.0D + t0 * 39.0D - time * 0.29D));
                quad(pose, vc, p00, p01, p11, p10, 1.0F, 0.40F + heat * 0.50F,
                        0.94F + heat * 0.06F, fade * 0.78F, (float) (j / (double) sides), (float) t0,
                        (float) ((j + 1) / (double) sides), (float) t0, (float) ((j + 1) / (double) sides), (float) t1,
                        (float) (j / (double) sides), (float) t1, dir);
            }
        }
        // Three drifting rupture ribbons are asymmetrical and follow changing pressure waves.
        for (int ribbon = 0; ribbon < 3; ribbon++) {
            double phase = time * (ribbon % 2 == 0 ? 0.17D : -0.14D) + ribbon * 2.094D;
            Vec3 prior = null;
            for (int i = 0; i <= 42; i++) {
                double t = i / 42.0D;
                double a = phase + t * Math.PI * 4.2D;
                Vec3 point = start.lerp(end, t).add(side.scale(Math.cos(a) * (3.0D + Math.sin(t * 17 + time * .2) * 1.3D)))
                        .add(up.scale(Math.sin(a * 1.13D) * (3.0D + Math.cos(t * 21 - time * .17) * 1.1D)));
                if (prior != null) drawRibbon(pose, vc, prior, point, 0.12D + ribbon * 0.035D, 1.0F, .86F, .52F, fade * .86F);
                prior = point;
            }
        }
    }

    private static void drawRiftAperture(PoseStack pose, VertexConsumer vc, Vec3 center, Vec3 normal, double radius, double time, float alpha) {
        drawGlyphRingFacing(pose, vc, center, normal, radius, time * .035D, 20, alpha);
        Vec3 u = perpendicular(normal), v = normal.cross(u).normalize();
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0D + time * 0.012D;
            Vec3 c = center.add(u.scale(Math.cos(a) * radius * .78D)).add(v.scale(Math.sin(a) * radius * .78D));
            drawOrb(pose, vc, c, 0.65D + 0.25D * Math.sin(time * .18D + i), time * .04D + i, alpha, i);
        }
        drawGlyphRingFacing(pose, vc, center.add(normal.scale(.18D)), normal, radius * .55D, -time * .053D, 12, alpha * .75F);
    }

    private static void drawShatterRift(PoseStack pose, VertexConsumer vc, Vec3 center, double radius, double time, float progress) {
        drawOrb(pose, vc, center, radius * .84D, time * .05D, 0.26F + progress * 0.32F, 8);
        for (int i = 0; i < 24; i++) {
            double a = i * 2.3999632297D + time * 0.009D;
            double h = Math.sin(i * 1.7D + time * .025D) * radius * .65D;
            Vec3 start = center.add(Math.cos(a) * radius * .25D, h * 0.15D, Math.sin(a) * radius * .25D);
            Vec3 tip = center.add(Math.cos(a + 0.14D) * radius * (0.8D + progress * .45D), h,
                    Math.sin(a + 0.14D) * radius * (0.8D + progress * .45D));
            drawRibbon(pose, vc, start, tip, 0.07D + (i % 4) * 0.03D, .38F, .14F, .72F, .76F);
            drawOrb(pose, vc, tip, .15D + (i % 3) * .06D, time * .1D + i, .72F, i);
        }
        drawGlyphRing(pose, vc, center, radius * 1.08D, time * 0.03D, 28, .64F, 7);
    }

    private static void drawGlyphRing(PoseStack pose, VertexConsumer vc, Vec3 center, double radius,
                                      double rotation, int count, float alpha, int variant) {
        PoseStack.Pose matrix = pose.last();
        drawRing(pose, vc, center, radius, .055D, rotation, alpha * .75F, 0.35F, 0.92F, 1.0F);
        drawRing(pose, vc, center.add(0.0D, .035D, 0.0D), radius * .86D, .025D, -rotation * 1.31D,
                alpha * .54F, 1.0F, .78F, .34F);
        Vec3 right = new Vec3(1, 0, 0), front = new Vec3(0, 0, 1);
        for (int i = 0; i < count; i++) {
            double a = rotation + i * Math.PI * 2.0D / count;
            Vec3 radial = right.scale(Math.cos(a)).add(front.scale(Math.sin(a)));
            Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
            Vec3 p = center.add(radial.scale(radius * .93D));
            double length = .28D + (i % 3) * .12D;
            drawRibbon(pose, vc, p.subtract(tangent.scale(length)).add(0, .018D, 0),
                    p.add(tangent.scale(length)).add(0, .018D, 0), .036D + variant * .003D,
                    variant % 2 == 0 ? .32F : .72F, .85F, 1.0F, alpha * .86F);
            if (i % 3 == 0) drawOrb(pose, vc, p.add(0, .05D, 0), .14D, rotation + i, alpha, variant);
        }
    }

    private static void drawGlyphRingFacing(PoseStack pose, VertexConsumer vc, Vec3 center, Vec3 normal,
                                             double radius, double rotation, int count, float alpha) {
        Vec3 n = normal.normalize();
        Vec3 u = perpendicular(n), v = n.cross(u).normalize();
        drawRingFacing(pose, vc, center, n, radius, .08D, rotation, alpha, .40F, .82F, 1.0F);
        drawRingFacing(pose, vc, center.add(n.scale(.04D)), n, radius * .72D, .03D, -rotation * 1.4D, alpha * .68F, 1.0F, .75F, .31F);
        for (int i = 0; i < count; i++) {
            double a = rotation + i * Math.PI * 2.0D / count;
            Vec3 radial = u.scale(Math.cos(a)).add(v.scale(Math.sin(a)));
            Vec3 center2 = center.add(radial.scale(radius * .88D));
            Vec3 tangent = n.cross(radial).normalize();
            drawRibbon(pose, vc, center2.subtract(tangent.scale(.24D)), center2.add(tangent.scale(.24D)),
                    .045D, .53F, .91F, 1.0F, alpha);
        }
    }

    private static void drawOrb(PoseStack pose, VertexConsumer vc, Vec3 center, double radius,
                                double rotation, float alpha, int palette) {
        int latitudes = 10, longitudes = 18;
        PoseStack.Pose matrix = pose.last();
        for (int lat = 0; lat < latitudes; lat++) {
            double t0 = Math.PI * lat / latitudes, t1 = Math.PI * (lat + 1) / latitudes;
            for (int lon = 0; lon < longitudes; lon++) {
                double a0 = rotation + Math.PI * 2.0D * lon / longitudes;
                double a1 = rotation + Math.PI * 2.0D * (lon + 1) / longitudes;
                Vec3 p0 = spherePoint(center, radius, t0, a0);
                Vec3 p1 = spherePoint(center, radius, t0, a1);
                Vec3 p2 = spherePoint(center, radius, t1, a1);
                Vec3 p3 = spherePoint(center, radius, t1, a0);
                float heat = (float) (.5D + .5D * Math.sin(a0 * 3.0D + t0 * 5.0D + rotation));
                float r = palette % 3 == 1 ? 1.0F : .48F + heat * .48F;
                float g = palette % 3 == 1 ? .72F + heat * .26F : .63F + heat * .34F;
                float b = palette % 3 == 1 ? .22F : 1.0F;
                Vec3 normal = p0.add(p1).add(p2).add(p3).scale(.25D).subtract(center).normalize();
                quad(pose, vc, p0, p1, p2, p3, r, g, b, alpha * .55F,
                        lon / (float) longitudes, lat / (float) latitudes,
                        (lon + 1) / (float) longitudes, lat / (float) latitudes,
                        (lon + 1) / (float) longitudes, (lat + 1) / (float) latitudes,
                        lon / (float) longitudes, (lat + 1) / (float) latitudes, normal);
            }
        }
    }

    private static void drawRing(PoseStack pose, VertexConsumer vc, Vec3 center, double radius, double thickness,
                                 double rotation, float alpha, float r, float g, float b) {
        int segments = 64;
        for (int i = 0; i < segments; i++) {
            double a0 = rotation + Math.PI * 2.0D * i / segments;
            double a1 = rotation + Math.PI * 2.0D * (i + 1) / segments;
            Vec3 o0 = center.add(Math.cos(a0) * (radius + thickness), 0, Math.sin(a0) * (radius + thickness));
            Vec3 o1 = center.add(Math.cos(a1) * (radius + thickness), 0, Math.sin(a1) * (radius + thickness));
            Vec3 i1 = center.add(Math.cos(a1) * (radius - thickness), 0, Math.sin(a1) * (radius - thickness));
            Vec3 i0 = center.add(Math.cos(a0) * (radius - thickness), 0, Math.sin(a0) * (radius - thickness));
            quad(pose, vc, o0, i0, i1, o1, r, g, b, alpha, 0, 0, 0, 1, 1, 1, 1, 0, new Vec3(0, 1, 0));
        }
    }

    private static void drawRingFacing(PoseStack pose, VertexConsumer vc, Vec3 center, Vec3 normal,
                                       double radius, double thickness, double rotation, float alpha,
                                       float r, float g, float b) {
        Vec3 n = normal.normalize(), u = perpendicular(normal), v = n.cross(u).normalize();
        int segments = 48;
        for (int i = 0; i < segments; i++) {
            double a0 = rotation + Math.PI * 2.0D * i / segments;
            double a1 = rotation + Math.PI * 2.0D * (i + 1) / segments;
            Vec3 o0 = center.add(u.scale(Math.cos(a0) * (radius + thickness))).add(v.scale(Math.sin(a0) * (radius + thickness)));
            Vec3 o1 = center.add(u.scale(Math.cos(a1) * (radius + thickness))).add(v.scale(Math.sin(a1) * (radius + thickness)));
            Vec3 i1 = center.add(u.scale(Math.cos(a1) * (radius - thickness))).add(v.scale(Math.sin(a1) * (radius - thickness)));
            Vec3 i0 = center.add(u.scale(Math.cos(a0) * (radius - thickness))).add(v.scale(Math.sin(a0) * (radius - thickness)));
            quad(pose, vc, o0, o1, i1, i0, r, g, b, alpha, 0, 0, 1, 0, 1, 1, 0, 1, n);
        }
    }

    private static void drawGroundRipple(PoseStack pose, VertexConsumer vc, Vec3 center,
                                         double radius, double time, float alpha) {
        for (int i = 0; i < 3; i++) drawRing(pose, vc, center.add(0, .02D + i * .025D, 0),
                radius * (.54D + i * .28D) + Math.sin(time * .24D - i) * .22D, .09D,
                time * (.027D + i * .008D), alpha * (1.0F - i * .22F), .32F, .84F, 1.0F);
    }

    private static void drawTendril(PoseStack pose, VertexConsumer vc, Vec3 start, Vec3 end,
                                    double time, int index, float width) {
        Vec3 previous = start;
        int segments = 16;
        for (int i = 1; i <= segments; i++) {
            double t = i / (double) segments;
            double bend = Math.sin(t * Math.PI) * (0.65D + .22D * Math.sin(time * .19D + index));
            Vec3 point = start.lerp(end, t).add(Math.sin(t * 3.4D + time * .11D + index) * bend,
                    Math.sin(t * 4.1D + time * .15D + index * 1.7D) * bend,
                    Math.cos(t * 3.2D + time * .13D + index) * bend);
            drawRibbon(pose, vc, previous, point, width * (1.0D - .52D * t), 1.0F, .19F, .85F, .72F);
            previous = point;
        }
        drawOrb(pose, vc, end, .20D, time * .07D + index, .78F, index);
    }

    private static void drawFilamentLashes(PoseStack pose, VertexConsumer vc, Vec3 center, Vec3 dir,
                                            double reach, double time, float progress) {
        Vec3 side = perpendicular(dir), up = dir.cross(side).normalize();
        for (int i = 0; i < 10; i++) {
            double a = i * Math.PI * .2D + time * .03D;
            Vec3 start = center.add(side.scale(Math.cos(a) * .6D)).add(up.scale(Math.sin(a) * .6D));
            Vec3 end = center.add(dir.scale(reach)).add(side.scale(Math.cos(a + .5D) * (2.0D + progress * 2.0D)))
                    .add(up.scale(Math.sin(a + .5D) * (2.0D + progress * 2.0D)));
            drawTendril(pose, vc, start, end, time, i, .12F);
        }
    }

    private static void drawRibbon(PoseStack pose, VertexConsumer vc, Vec3 a, Vec3 b, double width,
                                   float r, float g, float bl, float alpha) {
        Vec3 direction = b.subtract(a);
        if (direction.lengthSqr() < 1.0E-6D) return;
        Vec3 cameraFacing = direction.cross(new Vec3(0, 1, 0));
        if (cameraFacing.lengthSqr() < 1.0E-6D) cameraFacing = direction.cross(new Vec3(1, 0, 0));
        cameraFacing = cameraFacing.normalize().scale(width);
        Vec3 p0 = a.subtract(cameraFacing), p1 = a.add(cameraFacing), p2 = b.add(cameraFacing), p3 = b.subtract(cameraFacing);
        quad(pose, vc, p0, p1, p2, p3, r, g, bl, alpha, 0, 0, 1, 0, 1, 1, 0, 1, cameraFacing.normalize());
    }

    private static void quad(PoseStack pose, VertexConsumer vc, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
                             float r, float g, float bl, float alpha,
                             float au, float av, float bu, float bv, float cu, float cv, float du, float dv,
                             Vec3 normal) {
        PoseStack.Pose current = pose.last();
        vertex(vc, current, a, au, av, r, g, bl, alpha, normal);
        vertex(vc, current, b, bu, bv, r, g, bl, alpha, normal);
        vertex(vc, current, c, cu, cv, r, g, bl, alpha, normal);
        vertex(vc, current, d, du, dv, r, g, bl, alpha, normal);
    }

    private static void vertex(VertexConsumer vc, PoseStack.Pose pose, Vec3 p, float u, float v,
                               float r, float g, float b, float a, Vec3 normal) {
        Matrix4f matrix = pose.pose();
        Matrix3f normalMatrix = pose.normal();
        vc.vertex(matrix, (float) p.x, (float) p.y, (float) p.z)
                .color(clampColor(r), clampColor(g), clampColor(b), clampColor(a)).uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(normalMatrix, (float) normal.x, (float) normal.y, (float) normal.z).endVertex();
    }

    private static Vec3 spherePoint(Vec3 c, double r, double theta, double phi) {
        return c.add(Math.cos(phi) * Math.sin(theta) * r, Math.cos(theta) * r, Math.sin(phi) * Math.sin(theta) * r);
    }

    private static Vec3 perpendicular(Vec3 direction) {
        Vec3 reference = Math.abs(direction.y) < .92D ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        return direction.cross(reference).normalize();
    }

    private static Vec3 directionFromYawPitch(float yaw, float pitch) {
        float yr = yaw * Mth.DEG_TO_RAD, pr = pitch * Mth.DEG_TO_RAD;
        return new Vec3(-Math.sin(yr) * Math.cos(pr), -Math.sin(pr), Math.cos(yr) * Math.cos(pr)).normalize();
    }

    private static double plasmaLobe(double t, double a, double time) {
        double value = 1.0D + .22D * Math.sin(a * 3.0D + t * 23.0D - time * .28D)
                + .11D * Math.sin(a * 7.0D - t * 41.0D + time * .19D);
        return Math.max(.52D, Math.min(1.4D, value));
    }

    private static float clampColor(float v) { return Mth.clamp(Float.isFinite(v) ? v : 0.0F, 0.0F, 1.0F); }
}
