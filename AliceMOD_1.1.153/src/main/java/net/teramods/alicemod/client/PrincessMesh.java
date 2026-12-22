package net.teramods.alicemod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Bounded, procedural mesh emitters shared by the Princess and her kin renderers. */
public final class PrincessMesh {
    private PrincessMesh() {}

    public static void emitTexturedSphere(PoseStack poseStack, VertexConsumer out,
                                          double cx, double cy, double cz, double radius,
                                          int longitude, int latitude,
                                          float red, float green, float blue, float alpha, int light) {
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        Matrix3f normal = pose.normal();
        for (int lat = 0; lat < latitude; lat++) {
            double v0 = lat / (double) latitude;
            double v1 = (lat + 1) / (double) latitude;
            double p0 = Math.PI * (v0 - 0.5D);
            double p1 = Math.PI * (v1 - 0.5D);
            for (int lon = 0; lon < longitude; lon++) {
                double u0 = lon / (double) longitude;
                double u1 = (lon + 1) / (double) longitude;
                Vec3 a = spherePoint(cx, cy, cz, radius, p0, u0 * Math.PI * 2.0D);
                Vec3 b = spherePoint(cx, cy, cz, radius, p1, u0 * Math.PI * 2.0D);
                Vec3 c = spherePoint(cx, cy, cz, radius, p1, u1 * Math.PI * 2.0D);
                Vec3 d = spherePoint(cx, cy, cz, radius, p0, u1 * Math.PI * 2.0D);
                uvVertex(out, matrix, normal, a, (float) u0, (float) v0, red, green, blue, alpha, light);
                uvVertex(out, matrix, normal, b, (float) u0, (float) v1, red, green, blue, alpha, light);
                uvVertex(out, matrix, normal, c, (float) u1, (float) v1, red, green, blue, alpha, light);
                uvVertex(out, matrix, normal, d, (float) u1, (float) v0, red, green, blue, alpha, light);
            }
        }
    }

    /** High-density turbulent plasma volume; the radius and centerline evolve independently along its length. */
    public static void emitTurbulentBeam(PoseStack poseStack, VertexConsumer out, Vec3 start, Vec3 end,
                                         double radius, double phase, float red, float green, float blue,
                                         float alpha, int rings, int segments, double turbulence) {
        Vec3 axis = end.subtract(start).normalize();
        Vec3 helper = Math.abs(axis.y) < 0.92D ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 side = axis.cross(helper).normalize();
        Vec3 up = axis.cross(side).normalize();
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        Matrix3f normal = pose.normal();
        for (int i = 0; i < rings; i++) {
            double t0 = i / (double) rings;
            double t1 = (i + 1) / (double) rings;
            double beamLength = start.distanceTo(end);
            Vec3 c0 = beamCenter(start, axis, beamLength, radius, phase, t0, turbulence);
            Vec3 c1 = beamCenter(start, axis, beamLength, radius, phase, t1, turbulence);
            double envelope0 = 0.82D + 0.14D * Math.sin(t0 * 19.0D + phase * 0.7D)
                    + 0.08D * Math.sin(t0 * 43.0D - phase * 1.3D);
            double envelope1 = 0.82D + 0.14D * Math.sin(t1 * 19.0D + phase * 0.7D)
                    + 0.08D * Math.sin(t1 * 43.0D - phase * 1.3D);
            float alpha0 = alpha * (float) (0.73D + 0.27D * Math.sin(t0 * Math.PI));
            for (int j = 0; j < segments; j++) {
                double a0 = j / (double) segments * Math.PI * 2.0D;
                double a1 = (j + 1) / (double) segments * Math.PI * 2.0D;
                double n0 = 1.0D + 0.12D * Math.sin(a0 * 5.0D + t0 * 51.0D + phase)
                        + 0.055D * Math.sin(a0 * 11.0D - t0 * 91.0D + phase * 1.7D);
                double n1 = 1.0D + 0.12D * Math.sin(a1 * 5.0D + t1 * 51.0D + phase)
                        + 0.055D * Math.sin(a1 * 11.0D - t1 * 91.0D + phase * 1.7D);
                double r0 = radius * envelope0 * n0;
                double r1 = radius * envelope1 * n1;
                Vec3 v00 = c0.add(side.scale(Math.cos(a0) * r0)).add(up.scale(Math.sin(a0) * r0));
                Vec3 v01 = c0.add(side.scale(Math.cos(a1) * r0)).add(up.scale(Math.sin(a1) * r0));
                Vec3 v11 = c1.add(side.scale(Math.cos(a1) * r1)).add(up.scale(Math.sin(a1) * r1));
                Vec3 v10 = c1.add(side.scale(Math.cos(a0) * r1)).add(up.scale(Math.sin(a0) * r1));
                float shimmer = (float) (0.82D + 0.18D * Math.sin(a0 * 7.0D + t0 * 28.0D + phase));
                float hotR = Math.min(1.0F, red * shimmer + 0.12F);
                float hotG = Math.min(1.0F, green * (0.88F + shimmer * 0.12F));
                float hotB = Math.min(1.0F, blue * (0.82F + shimmer * 0.18F));
                float u0 = (float) (t0 * 4.5D + phase * 0.03D);
                float u1 = (float) (t1 * 4.5D + phase * 0.03D);
                float w0 = (float) (j / (double) segments);
                float w1 = (float) ((j + 1) / (double) segments);
                uvVertex(out, matrix, normal, v00, u0, w0, hotR, hotG, hotB, alpha0, LightTexture.FULL_BRIGHT);
                uvVertex(out, matrix, normal, v01, u0, w1, hotR, hotG, hotB, alpha0, LightTexture.FULL_BRIGHT);
                uvVertex(out, matrix, normal, v11, u1, w1, hotR, hotG, hotB, alpha0, LightTexture.FULL_BRIGHT);
                uvVertex(out, matrix, normal, v10, u1, w0, hotR, hotG, hotB, alpha0, LightTexture.FULL_BRIGHT);
            }
        }
    }

    /** A braided plasma filament orbiting the primary beam, not a second solid tube. */
    public static void emitHelicalRibbon(PoseStack poseStack, VertexConsumer out, Vec3 start, Vec3 end,
                                         double orbitRadius, double ribbonWidth, double turns, double phase,
                                         float red, float green, float blue, float alpha, int steps) {
        Vec3 axis = end.subtract(start).normalize();
        Vec3 helper = Math.abs(axis.y) < 0.92D ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 side = axis.cross(helper).normalize();
        Vec3 up = axis.cross(side).normalize();
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        Matrix3f normal = pose.normal();
        for (int i = 0; i < steps; i++) {
            double t0 = i / (double) steps;
            double t1 = (i + 1) / (double) steps;
            double a0 = phase + t0 * turns * Math.PI * 2.0D;
            double a1 = phase + t1 * turns * Math.PI * 2.0D;
            Vec3 p0 = start.add(axis.scale(start.distanceTo(end) * t0))
                    .add(side.scale(Math.cos(a0) * orbitRadius)).add(up.scale(Math.sin(a0) * orbitRadius));
            Vec3 p1 = start.add(axis.scale(start.distanceTo(end) * t1))
                    .add(side.scale(Math.cos(a1) * orbitRadius)).add(up.scale(Math.sin(a1) * orbitRadius));
            Vec3 radial0 = side.scale(Math.cos(a0)).add(up.scale(Math.sin(a0))).normalize().scale(ribbonWidth);
            Vec3 radial1 = side.scale(Math.cos(a1)).add(up.scale(Math.sin(a1))).normalize().scale(ribbonWidth);
            float fade = (float) (0.62D + 0.38D * Math.sin(Math.PI * t0));
            uvVertex(out, matrix, normal, p0.subtract(radial0), (float) t0 * 3.0F, 0, red, green, blue, alpha * fade, LightTexture.FULL_BRIGHT);
            uvVertex(out, matrix, normal, p0.add(radial0), (float) t0 * 3.0F, 1, red, green, blue, alpha * fade, LightTexture.FULL_BRIGHT);
            uvVertex(out, matrix, normal, p1.add(radial1), (float) t1 * 3.0F, 1, red, green, blue, alpha * fade, LightTexture.FULL_BRIGHT);
            uvVertex(out, matrix, normal, p1.subtract(radial1), (float) t1 * 3.0F, 0, red, green, blue, alpha * fade, LightTexture.FULL_BRIGHT);
        }
    }

    private static Vec3 beamCenter(Vec3 start, Vec3 axis, double beamLength, double radius, double phase, double t, double turbulence) {
        double driftA = Math.sin(t * 15.0D + phase) * radius * turbulence * 0.18D;
        double driftB = Math.cos(t * 21.0D - phase * 1.2D) * radius * turbulence * 0.14D;
        Vec3 helper = Math.abs(axis.y) < 0.92D ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 side = axis.cross(helper).normalize();
        Vec3 up = axis.cross(side).normalize();
        return start.add(axis.scale(t * beamLength))
                .add(side.scale(driftA)).add(up.scale(driftB));
    }

    private static Vec3 spherePoint(double cx, double cy, double cz, double radius, double latitude, double longitude) {
        double y = Math.sin(latitude);
        double ring = Math.cos(latitude);
        return new Vec3(cx + Math.cos(longitude) * ring * radius,
                cy + y * radius, cz + Math.sin(longitude) * ring * radius);
    }

    private static void uvVertex(VertexConsumer out, Matrix4f matrix, Matrix3f normalMatrix, Vec3 point,
                                 float u, float v, float red, float green, float blue, float alpha, int light) {
        Vec3 normal = point.normalize();
        out.vertex(matrix, (float) point.x, (float) point.y, (float) point.z)
                .color(red, green, blue, alpha).uv(u, v).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light).normal(normalMatrix, (float) normal.x, (float) normal.y, (float) normal.z).endVertex();
    }
}
