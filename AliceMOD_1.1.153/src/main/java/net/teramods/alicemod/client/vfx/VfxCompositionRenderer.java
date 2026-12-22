package net.teramods.alicemod.client.vfx;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.client.vfx.VfxEngine.ActiveEffect;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

/** JSON-driven layered mesh composition. A single batch is emitted for each cached shader module. */
public final class VfxCompositionRenderer {
    private static final int MAX_VERTICES = 84_000;
    private static final int MAX_VISIBLE_LAYERS = 640;
    private static boolean rendererFailureLogged;

    private VfxCompositionRenderer() {}

    public static void render(List<ActiveEffect> effects, long tick, float partialTick,
                              Matrix4f matrix, Vec3 camera, int quality) {
        if (effects == null || effects.isEmpty() || quality <= 0) return;
        EnumMap<VfxShaderLibrary.Module, List<Vertex>> batches = new EnumMap<>(VfxShaderLibrary.Module.class);
        for (VfxShaderLibrary.Module module : VfxShaderLibrary.Module.values()) batches.put(module, new ArrayList<>());
        int vertexBudget = MAX_VERTICES;
        int layerBudget = MAX_VISIBLE_LAYERS;
        int segments = quality >= 3 ? 44 : quality == 2 ? 30 : 18;

        for (ActiveEffect effect : effects) {
            if (effect.position().distanceToSqr(camera) > 132.0D * 132.0D) continue;
            VfxDefinition definition = VfxDefinitionManager.INSTANCE.get(effect.definitionId());
            if (definition == null) continue;
            float age = Math.max(0.0F, (tick - effect.createdTick()) + partialTick);
            for (VfxDefinition.Layer layer : definition.layers) {
                if (layerBudget <= 0 || vertexBudget <= 0) break;
                int used = drawLayerTree(batches, definition, layer, effect, age, 1.0F,
                        Vec3.ZERO, 0.0F, matrix, segments, vertexBudget, 0);
                if (used > 0) {
                    vertexBudget -= used;
                    layerBudget--;
                }
            }
            if (vertexBudget <= 0 || layerBudget <= 0) break;
        }

        for (VfxShaderLibrary.Module module : VfxShaderLibrary.Module.values()) {
            List<Vertex> vertices = batches.get(module);
            if (vertices == null || vertices.isEmpty()) continue;
            try {
                if (VfxShaderLibrary.get() != null) {
                    RenderSystem.setShader(VfxShaderLibrary::get);
                    VfxShaderLibrary.configure(module, (tick + partialTick) / 20.0F,
                            module == VfxShaderLibrary.Module.NOISE || module == VfxShaderLibrary.Module.DISTORTION ? .22F : .12F,
                            1.15F, module == VfxShaderLibrary.Module.BLOOM || module == VfxShaderLibrary.Module.EMISSIVE ? 2.25F : 1.75F);
                } else {
                    RenderSystem.setShader(GameRenderer::getPositionColorShader);
                }
                BufferBuilder builder = Tesselator.getInstance().getBuilder();
                builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
                for (Vertex vertex : vertices) {
                    builder.vertex(matrix, vertex.x, vertex.y, vertex.z)
                            .color(vertex.r, vertex.g, vertex.b, vertex.a).endVertex();
                }
                BufferUploader.drawWithShader(builder.end());
            } catch (RuntimeException | LinkageError failure) {
                if (!rendererFailureLogged) {
                    rendererFailureLogged = true;
                    AliceMOD.LOGGER.error("AliceMOD VFX composition batch failed; legacy VFX meshes remain active", failure);
                }
                return;
            }
        }
    }

    private static int drawLayerTree(EnumMap<VfxShaderLibrary.Module, List<Vertex>> batches,
                                     VfxDefinition definition, VfxDefinition.Layer layer,
                                     ActiveEffect effect, float age, float inheritedScale,
                                     Vec3 inheritedOffset, float inheritedRotation,
                                     Matrix4f matrix, int segments, int vertexBudget, int depth) {
        if (layer == null || depth > 3 || vertexBudget <= 0) return 0;
        float duration = layer.duration_ticks > 0.0F ? layer.duration_ticks
                : Math.max(1.0F, definition.duration_ticks - layer.start_tick);
        float localAge = age - layer.start_tick;
        if (localAge < 0.0F || localAge > duration) return 0;
        float linear = Mth.clamp(localAge / duration, 0.0F, 1.0F);
        float t = ease(linear, layer.easing);
        float pulse = .94F + .06F * Mth.sin((age * layer.animation_speed + effect.seed() * .001F) * .75F);
        float localScale = lerp(layer.scale, layer.scale_end, t) * inheritedScale * pulse;
        float opacity = Mth.clamp(lerp(layer.opacity, layer.opacity_end, t), 0.0F, 1.0F);
        float rotation = inheritedRotation + layer.rotation + layer.rotation_speed * localAge * layer.animation_speed;
        Vec3 offset = inheritedOffset.add(layer.move_x * linear, layer.move_y * linear, layer.move_z * linear);
        Vec3 center = effect.position().add(offset);
        float[] color = colorAt(layer, definition, linear);
        float intensityAlpha = Mth.clamp(.58F + layer.intensity * .22F, .0F, 1.0F);
        float alpha = opacity * intensityAlpha;
        VfxShaderLibrary.Module module = VfxShaderLibrary.Module.fromName(layer.shader);
        List<Vertex> out = batches.get(module);
        int before = out.size();
        drawShape(out, layer.shape, center, effect.end(), localScale, alpha, rotation,
                color[0], color[1], color[2], segments, effect.seed(), linear, layer.noise_strength);
        int added = out.size() - before;
        if (added > vertexBudget) {
            out.subList(before, out.size()).clear();
            return 0;
        }

        for (VfxDefinition.Layer child : layer.children) {
            if (added >= vertexBudget) break;
            added += drawLayerTree(batches, definition, child, effect, age, localScale,
                    offset, rotation, matrix, segments, vertexBudget - added, depth + 1);
        }
        return added;
    }

    private static float[] colorAt(VfxDefinition.Layer layer, VfxDefinition definition, float t) {
        String presetName = layer.preset == null || layer.preset.isBlank() ? definition.preset : layer.preset;
        VfxDefinition.Preset preset = VfxDefinitionManager.INSTANCE.getPreset(presetName);
        String first = resolveColor(layer.color, preset);
        String second = resolveColor(layer.color_end, preset);
        float[] a = parseHex(first, new float[]{.33F, .84F, 1.0F});
        float[] b = parseHex(second, new float[]{1.0F, 1.0F, 1.0F});
        return new float[]{lerp(a[0], b[0], t), lerp(a[1], b[1], t), lerp(a[2], b[2], t)};
    }

    private static String resolveColor(String value, VfxDefinition.Preset preset) {
        if (value == null || value.isBlank()) return preset == null ? "#55D8FF" : preset.primary;
        if (preset != null) {
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "$primary" -> preset.primary;
                case "$secondary" -> preset.secondary;
                case "$accent" -> preset.accent;
                default -> value;
            };
        }
        return value;
    }

    private static float[] parseHex(String value, float[] fallback) {
        try {
            if (value == null || !value.matches("#[0-9a-fA-F]{6}")) return fallback;
            int rgb = Integer.parseInt(value.substring(1), 16);
            return new float[]{((rgb >> 16) & 255) / 255.0F, ((rgb >> 8) & 255) / 255.0F, (rgb & 255) / 255.0F};
        } catch (RuntimeException ignored) { return fallback; }
    }

    private static void drawShape(List<Vertex> out, String shape, Vec3 p, Vec3 end, float size, float alpha,
                                  float rotation, float r, float g, float b, int segments, int seed,
                                  float progress, float noise) {
        switch (shape == null ? "ring" : shape.toLowerCase(Locale.ROOT)) {
            case "sphere", "orb" -> sphere(out, p, size * .5F, alpha, r, g, b, Math.max(6, segments / 3), Math.max(10, segments / 2));
            case "ring" -> ring(out, p, size, rotation, alpha, r, g, b, segments, .09F);
            case "slash" -> slash(out, p, size, rotation, alpha, r, g, b, segments);
            case "shockwave" -> ring(out, p, size * (.28F + progress * 1.15F), rotation, alpha, r, g, b, segments, .18F);
            case "spiral" -> spiral(out, p, size, rotation, alpha, r, g, b, segments);
            case "beam", "ribbon" -> beam(out, p, end, size * .22F, rotation, alpha, r, g, b, segments);
            case "pillar" -> beam(out, p, p.add(0.0D, size * 1.8D, 0.0D), size * .22F, rotation,
                    alpha, r, g, b, segments);
            case "shield" -> shield(out, p, size, rotation, alpha, r, g, b, segments);
            case "shards", "dissolve" -> shards(out, p, size, rotation, alpha, r, g, b, seed, progress, noise);
            case "aura" -> {
                sphere(out, p, size * .42F, alpha * .24F, r, g, b, Math.max(6, segments / 4), Math.max(10, segments / 2));
                ring(out, p, size, rotation, alpha * .84F, r, g, b, segments, .06F);
                ring(out, p.add(0, size * .11, 0), size * .82F, -rotation * 1.17F, alpha * .5F,
                        Math.min(1, r * 1.15F), Math.min(1, g * 1.15F), Math.min(1, b * 1.15F), segments, .035F);
            }
            case "scan" -> scan(out, p, size, rotation, alpha, r, g, b, segments);
            case "flare" -> {
                sphere(out, p, size * .35F, alpha, r, g, b, 7, 12);
                ring(out, p, size * .7F, rotation, alpha * .7F, 1, 1, 1, segments, .035F);
            }
            default -> ring(out, p, size, rotation, alpha, r, g, b, segments, .08F);
        }
    }

    private static void ring(List<Vertex> out, Vec3 c, float radius, float rot, float a,
                             float r, float g, float b, int segments, float width) {
        float inner = Math.max(.001F, radius * (1.0F - width));
        float outer = radius * (1.0F + width);
        for (int i = 0; i < segments; i++) {
            double a0 = rot + Math.PI * 2.0 * i / segments;
            double a1 = rot + Math.PI * 2.0 * (i + 1) / segments;
            Vec3 i0 = c.add(Math.cos(a0) * inner, 0, Math.sin(a0) * inner);
            Vec3 o0 = c.add(Math.cos(a0) * outer, 0, Math.sin(a0) * outer);
            Vec3 i1 = c.add(Math.cos(a1) * inner, 0, Math.sin(a1) * inner);
            Vec3 o1 = c.add(Math.cos(a1) * outer, 0, Math.sin(a1) * outer);
            quad(out, i0, o0, o1, i1, r, g, b, a);
        }
    }

    private static void sphere(List<Vertex> out, Vec3 c, float radius, float alpha,
                               float r, float g, float b, int latitudes, int longitudes) {
        for (int lat = 0; lat < latitudes; lat++) {
            double v0 = (double)lat / latitudes * Math.PI - Math.PI * .5;
            double v1 = (double)(lat + 1) / latitudes * Math.PI - Math.PI * .5;
            for (int lon = 0; lon < longitudes; lon++) {
                double u0 = (double)lon / longitudes * Math.PI * 2;
                double u1 = (double)(lon + 1) / longitudes * Math.PI * 2;
                Vec3 a0 = spherePoint(c, radius, v0, u0), a1 = spherePoint(c, radius, v0, u1);
                Vec3 b0 = spherePoint(c, radius, v1, u0), b1 = spherePoint(c, radius, v1, u1);
                tri(out, a0, b0, a1, r, g, b, alpha);
                tri(out, a1, b0, b1, r, g, b, alpha);
            }
        }
    }

    private static Vec3 spherePoint(Vec3 c, double radius, double lat, double lon) {
        double cos = Math.cos(lat);
        return c.add(Math.cos(lon) * cos * radius, Math.sin(lat) * radius, Math.sin(lon) * cos * radius);
    }

    private static void slash(List<Vertex> out, Vec3 c, float radius, float yaw, float alpha,
                              float r, float g, float b, int segments) {
        Vec3 right = new Vec3(Math.cos(yaw), 0, -Math.sin(yaw));
        for (int i = 0; i < segments; i++) {
            double t0 = -1.18 + 2.36 * i / segments;
            double t1 = -1.18 + 2.36 * (i + 1) / segments;
            Vec3 a = c.add(right.scale(Math.sin(t0) * radius)).add(0, Math.cos(t0) * radius, 0);
            Vec3 b0 = c.add(right.scale(Math.sin(t1) * radius)).add(0, Math.cos(t1) * radius, 0);
            Vec3 n0 = a.add(right.scale(radius * .035)).add(0, radius * .035, 0);
            Vec3 n1 = b0.add(right.scale(radius * .035)).add(0, radius * .035, 0);
            quad(out, a, n0, n1, b0, r, g, b, alpha);
        }
    }

    private static void spiral(List<Vertex> out, Vec3 center, float size, float rotation, float alpha,
                               float r, float g, float b, int segments) {
        int count = Math.max(18, segments * 2);
        Vec3 previous = null;
        for (int i = 0; i <= count; i++) {
            float t = (float)i / count;
            double angle = rotation + t * Math.PI * 5.0;
            double radius = size * (.18 + .27 * t);
            Vec3 point = center.add(Math.cos(angle) * radius, (t - .5) * size * 1.4, Math.sin(angle) * radius);
            if (previous != null) ribbon(out, previous, point, size * .012F, r, g, b, alpha * (1.0F - .25F * t));
            previous = point;
        }
    }

    private static void beam(List<Vertex> out, Vec3 start, Vec3 end, float radius, float rotation,
                             float alpha, float r, float g, float b, int segments) {
        Vec3 axis = end.subtract(start);
        if (axis.lengthSqr() < 1.0E-6) axis = new Vec3(Math.sin(rotation), 0, Math.cos(rotation)).scale(.01);
        Vec3 direction = axis.normalize();
        Vec3 helper = Math.abs(direction.y) < .94 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 side = direction.cross(helper).normalize();
        Vec3 up = direction.cross(side).normalize();
        for (int i = 0; i < segments; i++) {
            double a0 = Math.PI * 2.0 * i / segments;
            double a1 = Math.PI * 2.0 * (i + 1) / segments;
            Vec3 s0 = side.scale(Math.cos(a0) * radius).add(up.scale(Math.sin(a0) * radius));
            Vec3 s1 = side.scale(Math.cos(a1) * radius).add(up.scale(Math.sin(a1) * radius));
            quad(out, start.add(s0), start.add(s1), end.add(s1), end.add(s0), r, g, b, alpha);
        }
    }

    private static void shield(List<Vertex> out, Vec3 center, float radius, float yaw, float alpha,
                               float r, float g, float b, int segments) {
        Vec3 right = new Vec3(Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 forward = new Vec3(Math.sin(yaw), 0, Math.cos(yaw));
        Vec3 previous = null;
        int count = Math.max(12, segments / 2);
        for (int i = 0; i <= count; i++) {
            double t = -Math.PI * .48 + Math.PI * .96 * i / count;
            Vec3 point = center.add(right.scale(Math.sin(t) * radius)).add(0, Math.cos(t) * radius * .86, 0)
                    .add(forward.scale(radius * .22));
            if (previous != null) ribbon(out, previous, point, radius * .022F, r, g, b, alpha);
            previous = point;
        }
    }

    private static void scan(List<Vertex> out, Vec3 center, float size, float rotation, float alpha,
                             float r, float g, float b, int segments) {
        for (int i = 0; i < 3; i++) {
            float radius = size * (.34F + .28F * i);
            ring(out, center.add(0, size * (.04F + .04F * i), 0), radius,
                    rotation + i * .37F, alpha * (.9F - .2F * i), r, g, b, segments, .018F);
        }
    }

    private static void shards(List<Vertex> out, Vec3 center, float size, float rotation,
                               float alpha, float r, float g, float b, int seed,
                               float progress, float noise) {
        int count = 12;
        for (int i = 0; i < count; i++) {
            float random = hash(seed, i * 67 + 9);
            double angle = rotation + (Math.PI * 2.0 * i / count) + (random - .5) * noise;
            float dist = size * (.28F + random * (.38F + progress * .48F));
            Vec3 tip = center.add(Math.cos(angle) * dist, (hash(seed, i * 17 + 5) - .25) * dist, Math.sin(angle) * dist);
            Vec3 base = center.lerp(tip, .56);
            Vec3 side = new Vec3(-Math.sin(angle), .18, Math.cos(angle)).scale(size * (.035F + random * .035F));
            tri(out, base.subtract(side), base.add(side), tip, r, g, b, alpha * (.35F + .5F * random));
            ribbon(out, center.lerp(tip, .2), base, size * .012F, r, g, b, alpha * .22F);
        }
    }

    private static float hash(int seed, int salt) {
        int x = seed ^ (salt * 0x9E3779B9);
        x ^= x >>> 16; x *= 0x7feb352d; x ^= x >>> 15; x *= 0x846ca68b; x ^= x >>> 16;
        return (x & 0x00ffffff) / 16777215.0F;
    }

    private static void ribbon(List<Vertex> out, Vec3 a, Vec3 b, float width,
                               float r, float g, float blue, float alpha) {
        Vec3 axis = b.subtract(a);
        if (axis.lengthSqr() < 1.0E-8) return;
        Vec3 view = axis.cross(new Vec3(0, 1, 0));
        if (view.lengthSqr() < 1.0E-6) view = axis.cross(new Vec3(1, 0, 0));
        Vec3 half = view.normalize().scale(width);
        quad(out, a.subtract(half), a.add(half), b.add(half), b.subtract(half), r, g, blue, alpha);
    }

    private static void quad(List<Vertex> out, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
                             float r, float g, float blue, float alpha) {
        tri(out, a, b, c, r, g, blue, alpha);
        tri(out, a, c, d, r, g, blue, alpha);
    }

    private static void tri(List<Vertex> out, Vec3 a, Vec3 b, Vec3 c,
                            float r, float g, float blue, float alpha) {
        out.add(new Vertex((float)a.x, (float)a.y, (float)a.z, r, g, blue, alpha));
        out.add(new Vertex((float)b.x, (float)b.y, (float)b.z, r, g, blue, alpha));
        out.add(new Vertex((float)c.x, (float)c.y, (float)c.z, r, g, blue, alpha));
    }

    private static float ease(float t, String easing) {
        if ("linear".equalsIgnoreCase(easing)) return t;
        if ("ease_in".equalsIgnoreCase(easing)) return t * t;
        if ("ease_in_out".equalsIgnoreCase(easing)) return t * t * (3.0F - 2.0F * t);
        return 1.0F - (1.0F - t) * (1.0F - t);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    private record Vertex(float x, float y, float z, float r, float g, float b, float a) {}
}
