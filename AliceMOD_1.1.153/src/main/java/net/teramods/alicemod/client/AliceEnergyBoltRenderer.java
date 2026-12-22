package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceEnergyBolt;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Three-dimensional prismatic energy orb for Alice's normal rail shots and EX beam core. */
public final class AliceEnergyBoltRenderer extends EntityRenderer<AliceEnergyBolt> {
    private static final ResourceLocation TEXTURE = new ResourceLocation(AliceMOD.MODID, "textures/entity/energy_core.png");

    public AliceEnergyBoltRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public void render(AliceEnergyBolt entity, float entityYaw, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffer, int packedLight) {
        AliceVfxRenderer.recordTrail(entity.getUUID(), entity.position(), entity.isCinematic());
        poseStack.pushPose();

        float age = entity.tickCount + partialTick;
        boolean ex = entity.isCinematic();
        float pulse = 1.0f + (ex ? .12f : .085f) * (float)Math.sin(age * (ex ? .58f : .42f));
        float scale = (ex ? 1.34f : .94f) * pulse;
        poseStack.scale(scale, scale, scale);
        poseStack.mulPose(Axis.YP.rotation(age * (ex ? .075f : .11f)));
        poseStack.mulPose(Axis.XP.rotation(.42f + (float)Math.sin(age * .06f) * .16f));
        poseStack.mulPose(Axis.ZP.rotation(age * (ex ? .13f : .18f)));

        VertexConsumer consumer = buffer.getBuffer(RenderType.entityTranslucent(TEXTURE));
        Matrix4f pose = poseStack.last().pose();
        Matrix3f normal = poseStack.last().normal();
        int light = 15728880;

        // Nested spherical shells create a true volumetric orb: cold blue corona,
        // saturated cyan shell, and a white-hot center rather than flat billboard quads.
        drawSphere(consumer, pose, normal, light, .76f, ex ? .19f : .13f,
                .10f, .34f, 1.0f, ex ? 15 : 11, ex ? 28 : 20);
        drawSphere(consumer, pose, normal, light, .60f, ex ? .30f : .23f,
                .26f, .58f, 1.0f, ex ? 15 : 10, ex ? 28 : 20);
        drawSphere(consumer, pose, normal, light, .48f, ex ? .66f : .56f,
                ex ? .42f : .22f, .84f, 1.0f, ex ? 14 : 9, ex ? 26 : 18);
        drawSphere(consumer, pose, normal, light, .275f, 1.0f,
                .90f, .99f, 1.0f, ex ? 12 : 8, ex ? 22 : 16);

        // Two rotating crystal-energy gyres make the orb read as a spinning 3D object.
        poseStack.pushPose();
        poseStack.mulPose(Axis.XP.rotation((float)Math.PI * .5f));
        poseStack.mulPose(Axis.YP.rotation(age * (ex ? -.20f : .16f)));
        drawOrbitBand(consumer, poseStack.last().pose(), poseStack.last().normal(), light,
                ex ? .69f : .62f, ex ? .035f : .025f, .20f, .70f, 1.0f, ex ? .76f : .58f, 48);
        poseStack.popPose();

        poseStack.pushPose();
        poseStack.mulPose(Axis.ZP.rotation((float)Math.PI * .5f));
        poseStack.mulPose(Axis.YP.rotation(age * (ex ? .17f : -.23f)));
        drawOrbitBand(consumer, poseStack.last().pose(), poseStack.last().normal(), light,
                ex ? .78f : .70f, ex ? .025f : .018f, .66f, .24f, 1.0f, ex ? .66f : .42f, 44);
        poseStack.popPose();

        poseStack.pushPose();
        poseStack.mulPose(Axis.XP.rotation(.76f));
        poseStack.mulPose(Axis.ZP.rotation(-.58f));
        poseStack.mulPose(Axis.YP.rotation(age * (ex ? -.26f : .20f)));
        drawOrbitBand(consumer, poseStack.last().pose(), poseStack.last().normal(), light,
                ex ? .88f : .80f, ex ? .020f : .014f, .36f, .48f, 1.0f, ex ? .52f : .34f, 52);
        poseStack.popPose();

        // Tiny satellites sparkle around the core, giving the energy ball a prismatic edge.
        int satellites = ex ? 6 : 4;
        for (int i = 0; i < satellites; i++) {
            double angle = age * (ex ? .22 : .16) + Math.PI * 2.0 * i / satellites;
            float sx = (float)(Math.cos(angle) * (ex ? .83 : .75));
            float sy = (float)(Math.sin(angle * .83 + i * .7) * .18);
            float sz = (float)(Math.sin(angle) * (ex ? .83 : .75));
            poseStack.pushPose();
            poseStack.translate(sx, sy, sz);
            drawSphere(consumer, poseStack.last().pose(), poseStack.last().normal(), light,
                    ex ? .074f : .060f, ex ? .92f : .72f,
                    i % 2 == 0 ? .45f : .72f, i % 2 == 0 ? .90f : .44f, 1.0f, 6, 10);
            poseStack.popPose();
        }

        // A thin bright equator gives the sphere a white-cyan focus point at long distance.
        drawOrbitBand(consumer, pose, normal, light, .49f, .012f, .76f, .96f, 1.0f,
                ex ? .92f : .62f, 40);

        poseStack.popPose();
        super.render(entity, entityYaw, partialTick, poseStack, buffer, packedLight);
    }

    private static void drawSphere(VertexConsumer out, Matrix4f pose, Matrix3f normal, int light,
                                   float radius, float alpha, float tintR, float tintG, float tintB,
                                   int latitudes, int longitudes) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
        int r = Math.max(0, Math.min(255, Math.round(tintR * 255.0f)));
        int g = Math.max(0, Math.min(255, Math.round(tintG * 255.0f)));
        int b = Math.max(0, Math.min(255, Math.round(tintB * 255.0f)));
        for (int lat = 0; lat < latitudes; lat++) {
            float v0 = (float)lat / latitudes;
            float v1 = (float)(lat + 1) / latitudes;
            double phi0 = -Math.PI * .5 + Math.PI * v0;
            double phi1 = -Math.PI * .5 + Math.PI * v1;
            for (int lon = 0; lon < longitudes; lon++) {
                float u0 = (float)lon / longitudes;
                float u1 = (float)(lon + 1) / longitudes;
                double theta0 = Math.PI * 2.0 * u0;
                double theta1 = Math.PI * 2.0 * u1;
                sphereVertex(out, pose, normal, light, radius, phi0, theta0, u0, 1.0f - v0, r, g, b, a);
                sphereVertex(out, pose, normal, light, radius, phi1, theta0, u0, 1.0f - v1, r, g, b, a);
                sphereVertex(out, pose, normal, light, radius, phi1, theta1, u1, 1.0f - v1, r, g, b, a);
                sphereVertex(out, pose, normal, light, radius, phi0, theta0, u0, 1.0f - v0, r, g, b, a);
                sphereVertex(out, pose, normal, light, radius, phi1, theta1, u1, 1.0f - v1, r, g, b, a);
                sphereVertex(out, pose, normal, light, radius, phi0, theta1, u1, 1.0f - v0, r, g, b, a);
            }
        }
    }

    private static void sphereVertex(VertexConsumer out, Matrix4f pose, Matrix3f normal, int light,
                                     float radius, double latitude, double longitude, float u, float v,
                                     int r, int g, int b, int a) {
        double cosLatitude = Math.cos(latitude);
        float nx = (float)(Math.cos(longitude) * cosLatitude);
        float ny = (float)Math.sin(latitude);
        float nz = (float)(Math.sin(longitude) * cosLatitude);
        out.vertex(pose, nx * radius, ny * radius, nz * radius)
                .color(r, g, b, a).uv(u, v).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light).normal(normal, nx, ny, nz).endVertex();
    }

    /** A thin annular crystal band around the orb's core. */
    private static void drawOrbitBand(VertexConsumer out, Matrix4f pose, Matrix3f normal, int light,
                                      float radius, float thickness, float tintR, float tintG, float tintB,
                                      float alpha, int segments) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
        int r = Math.max(0, Math.min(255, Math.round(tintR * 255.0f)));
        int g = Math.max(0, Math.min(255, Math.round(tintG * 255.0f)));
        int b = Math.max(0, Math.min(255, Math.round(tintB * 255.0f)));
        for (int i = 0; i < segments; i++) {
            double a0 = Math.PI * 2.0 * i / segments;
            double a1 = Math.PI * 2.0 * (i + 1) / segments;
            float x0 = (float)Math.cos(a0), z0 = (float)Math.sin(a0);
            float x1 = (float)Math.cos(a1), z1 = (float)Math.sin(a1);
            float inner = radius - thickness, outer = radius + thickness;
            bandVertex(out, pose, normal, light, x0 * inner, 0, z0 * inner, (float)i / segments, 0, r, g, b, a);
            bandVertex(out, pose, normal, light, x0 * outer, 0, z0 * outer, (float)i / segments, 1, r, g, b, a);
            bandVertex(out, pose, normal, light, x1 * outer, 0, z1 * outer, (float)(i + 1) / segments, 1, r, g, b, a);
            bandVertex(out, pose, normal, light, x0 * inner, 0, z0 * inner, (float)i / segments, 0, r, g, b, a);
            bandVertex(out, pose, normal, light, x1 * outer, 0, z1 * outer, (float)(i + 1) / segments, 1, r, g, b, a);
            bandVertex(out, pose, normal, light, x1 * inner, 0, z1 * inner, (float)(i + 1) / segments, 0, r, g, b, a);
        }
    }

    private static void bandVertex(VertexConsumer out, Matrix4f pose, Matrix3f normal, int light,
                                   float x, float y, float z, float u, float v,
                                   int r, int g, int b, int a) {
        out.vertex(pose, x, y, z).color(r, g, b, a).uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normal, 0, 1, 0).endVertex();
    }

    @Override
    public ResourceLocation getTextureLocation(AliceEnergyBolt entity) { return TEXTURE; }
}
