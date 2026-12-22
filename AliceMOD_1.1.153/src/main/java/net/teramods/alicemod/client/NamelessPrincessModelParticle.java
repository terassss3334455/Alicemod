package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.NamelessPrincessEntity;

/**
 * Renders the independent Princess Actor as one custom model particle per viewer/tick.
 * The GeckoLib carrier below is local-only and is never inserted into ClientLevel.
 */
public final class NamelessPrincessModelParticle extends Particle {
    private static final int LIFETIME = 2;
    private static final double PRINCESS_MODEL_RENDER_DISTANCE_SQR = 144.0D * 144.0D;
    private static ClientLevel proxyLevel;
    private static NamelessPrincessEntity proxy;
    private final float yaw;
    private final float pitch;
    private final int action;
    private final int actionTicks;
    private final int phase;
    private final long logicalAge;
    private final boolean firstArrivalCinematic;

    private NamelessPrincessModelParticle(ClientLevel level, double x, double y, double z,
                                          double encodedYaw, double encodedPitch,
                                          double packedActionAndAge) {
        super(level, x, y, z, 0.0D, 0.0D, 0.0D);
        this.gravity = 0.0F;
        this.hasPhysics = false;
        this.lifetime = LIFETIME;
        this.yaw = (float)Mth.clamp(encodedYaw, -360.0D, 360.0D);
        this.pitch = (float)Mth.clamp(encodedPitch, -89.0D, 89.0D);
        long packed = Math.max(0L, (long)Math.floor(packedActionAndAge));
        this.firstArrivalCinematic = packed >= 10_000_000_000L;
        if (firstArrivalCinematic) packed -= 10_000_000_000L;
        this.action = (int)(packed / 1_000_000_000L);
        long rest = packed % 1_000_000_000L;
        this.phase = (int)(rest / 100_000_000L);
        rest %= 100_000_000L;
        this.actionTicks = (int)(rest / 10_000L);
        this.logicalAge = rest % 10_000L;
    }

    @Override public void tick() {
        this.xo = this.x; this.yo = this.y; this.zo = this.z;
        NamelessPrincessVfxRenderer.updateWorldState(new Vec3(this.x, this.y, this.z),
                logicalAge + age, phase, level.getGameTime());
        if (this.age++ >= this.lifetime) this.remove();
    }

    @Override public int getLightColor(float partialTick) { return LightTexture.FULL_BRIGHT; }
    @Override public boolean shouldCull() { return false; }
    @Override public ParticleRenderType getRenderType() { return ParticleRenderType.CUSTOM; }

    @Override public void render(com.mojang.blaze3d.vertex.VertexConsumer ignored, Camera camera, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != this.level) return;
        ClientLevel clientLevel = this.level;
        // The arrival UI is triggered by the first server projection even while the model
        // is concealed during reconstruction. Previously this call happened after the
        // concealment return, so the first-intro marker had already expired by the reveal.
        NamelessPrincessEntity introProxy = getProxy(clientLevel);
        if (introProxy != null) {
            introProxy.setClientRenderState(action, actionTicks + age, phase,
                    logicalAge + age, x, y, z, yaw, pitch);
            NamelessEndCinematic.onPrincessSeen(introProxy, firstArrivalCinematic, logicalAge + age);
        }
        // During the 20-second reconstruction, the Princess is still concealed. The same
        // carrier continues to update the client sky state, but the model is revealed only
        // in the final 40 ticks before the arrival burst.
        if (action == NamelessPrincessEntity.ACTION_RECONSTRUCTION && actionTicks + age < 360) return;
        double rx = Mth.lerp(partialTick, xo, x);
        double ry = Mth.lerp(partialTick, yo, y);
        double rz = Mth.lerp(partialTick, zo, z);
        Vec3 cameraPos = camera.getPosition();
        if (cameraPos.distanceToSqr(rx, ry, rz) > PRINCESS_MODEL_RENDER_DISTANCE_SQR) return;
        NamelessPrincessEntity renderProxy = getProxy(clientLevel);
        if (renderProxy == null) return;
        renderProxy.setClientRenderState(action, actionTicks + age, phase,
                logicalAge + age, rx, ry, rz, yaw, pitch);

        PoseStack pose = new PoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        try {
            @SuppressWarnings({"rawtypes", "unchecked"})
            EntityRenderer<NamelessPrincessEntity> renderer = (EntityRenderer)
                    mc.getEntityRenderDispatcher().getRenderer(renderProxy);
            pose.pushPose();
            try {
                pose.translate(rx - cameraPos.x, ry - cameraPos.y, rz - cameraPos.z);
                renderer.render(renderProxy, yaw, partialTick, pose, buffers, LightTexture.FULL_BRIGHT);
            } finally {
                pose.popPose();
                buffers.endBatch();
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("Nameless Princess model particle render failed", failure);
        }
    }

    private static NamelessPrincessEntity getProxy(ClientLevel level) {
        if (proxy == null || proxyLevel != level) {
            proxyLevel = level;
            proxy = AliceMOD.NAMELESS_PRINCESS.get().create(level);
            if (proxy != null) proxy.setInvulnerable(true);
        }
        return proxy;
    }

    /** Release the client-only model carrier when a world unloads or changes. */
    public static void clear() {
        proxy = null;
        proxyLevel = null;
    }

    public static final class Provider implements ParticleProvider<SimpleParticleType> {
        @Override public Particle createParticle(SimpleParticleType type, ClientLevel level,
                                                 double x, double y, double z,
                                                 double encodedYaw, double encodedPitch,
                                                 double packedActionAndAge) {
            return new NamelessPrincessModelParticle(level, x, y, z,
                    encodedYaw, encodedPitch, packedActionAndAge);
        }
    }
}
