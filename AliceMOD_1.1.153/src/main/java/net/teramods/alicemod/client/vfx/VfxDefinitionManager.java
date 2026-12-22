package net.teramods.alicemod.client.vfx;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.teramods.alicemod.AliceMOD;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/** Reloadable JSON library. Invalid files are skipped individually; the renderer keeps its fallback. */
public final class VfxDefinitionManager implements ResourceManagerReloadListener {
    public static final VfxDefinitionManager INSTANCE = new VfxDefinitionManager();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private volatile Map<String, VfxDefinition> definitions = Map.of();
    private volatile Map<String, VfxDefinition.Preset> presets = Map.of();
    private volatile Map<Integer, String> networkIds = Map.of();

    private VfxDefinitionManager() {}

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        Map<String, VfxDefinition> loadedDefinitions = new HashMap<>();
        Map<String, VfxDefinition.Preset> loadedPresets = new HashMap<>();
        Map<Integer, String> loadedNetworkIds = new HashMap<>();
        loadJsonResources(manager, "vfx/definitions", resource -> resource.getPath().endsWith(".json"), (id, resource) -> {
            try (var input = resource.open(); var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                VfxDefinition definition = GSON.fromJson(reader, VfxDefinition.class);
                if (definition == null) throw new IllegalArgumentException("empty definition");
                String resolvedId = safeId(definition.id, fileId(id));
                definition.id = resolvedId;
                sanitize(definition);
                if (definition.layers.isEmpty()) throw new IllegalArgumentException("definition has no layers");
                VfxDefinition previousDefinition = loadedDefinitions.putIfAbsent(resolvedId, definition);
                if (previousDefinition != null) {
                    AliceMOD.LOGGER.warn("AliceMOD VFX definition id {} is duplicated at {}; keeping the first definition",
                            resolvedId, id);
                    return;
                }
                if (definition.network_id >= 10 && definition.network_id <= 255) {
                    String previous = loadedNetworkIds.putIfAbsent(definition.network_id, resolvedId);
                    if (previous != null) AliceMOD.LOGGER.warn("AliceMOD VFX network id {} is duplicated by {}; keeping {}",
                            definition.network_id, resolvedId, previous);
                }
            } catch (Exception failure) {
                AliceMOD.LOGGER.warn("Skipped invalid AliceMOD VFX definition {}: {}", id, failure.toString());
            }
        });
        loadJsonResources(manager, "vfx/presets", resource -> resource.getPath().endsWith(".json"), (id, resource) -> {
            try (var input = resource.open(); var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                VfxDefinition.Preset preset = GSON.fromJson(reader, VfxDefinition.Preset.class);
                if (preset == null) throw new IllegalArgumentException("empty preset");
                preset.id = safeId(preset.id, fileId(id));
                preset.primary = safeColor(preset.primary, "#55D8FF");
                preset.secondary = safeColor(preset.secondary, "#8C69FF");
                preset.accent = safeColor(preset.accent, "#FFFFFF");
                loadedPresets.put(preset.id, preset);
            } catch (Exception failure) {
                AliceMOD.LOGGER.warn("Skipped invalid AliceMOD VFX preset {}: {}", id, failure.toString());
            }
        });

        definitions = Collections.unmodifiableMap(loadedDefinitions);
        presets = Collections.unmodifiableMap(loadedPresets);
        networkIds = Collections.unmodifiableMap(loadedNetworkIds);
        AliceMOD.LOGGER.info("Loaded {} AliceMOD VFX definitions and {} palettes",
                loadedDefinitions.size(), loadedPresets.size());
    }

    private interface ResourceConsumer { void accept(ResourceLocation id, Resource resource); }

    private static void loadJsonResources(ResourceManager manager, String directory,
                                          Predicate<ResourceLocation> filter, ResourceConsumer consumer) {
        try {
            manager.listResources(directory, filter).forEach(consumer::accept);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.warn("Could not scan AliceMOD VFX resources in {}: {}", directory, failure.toString());
        }
    }

    public VfxDefinition get(String id) { return definitions.get(id); }
    public VfxDefinition.Preset getPreset(String id) { return presets.get(id); }
    public String idForNetworkCue(int networkId) {
        if (networkId >= 0 && networkId <= 9) return switch (networkId) {
            case 0 -> "energy_orb";
            case 1 -> "energy_ring";
            case 2 -> "energy_slash";
            case 3 -> "energy_shockwave";
            case 4 -> "energy_spiral";
            case 5 -> "energy_shield";
            case 6 -> "energy_beam";
            case 7 -> "energy_pillar";
            case 8 -> "energy_impact";
            case 9 -> "energy_shards";
            default -> null;
        };
        return networkIds.get(networkId);
    }

    public Map<String, VfxDefinition> snapshot() { return definitions; }

    private static String fileId(ResourceLocation location) {
        String path = location.getPath();
        String prefix = "vfx/definitions/";
        if (path.startsWith(prefix)) path = path.substring(prefix.length());
        return path.endsWith(".json") ? path.substring(0, path.length() - 5) : path;
    }

    private static String safeId(String input, String fallback) {
        if (input == null || !input.matches("[a-z0-9_.-]{1,96}")) return fallback;
        return input;
    }

    private static String safeColor(String input, String fallback) {
        if (input == null || !input.matches("#[0-9a-fA-F]{6}")) return fallback;
        return input.toUpperCase(java.util.Locale.ROOT);
    }

    private static void sanitize(VfxDefinition definition) {
        definition.duration_ticks = clamp(definition.duration_ticks, 1, 1200);
        if (definition.preset == null || definition.preset.isBlank()) definition.preset = "energy";
        if (definition.layers == null) definition.layers = new java.util.ArrayList<>();
        if (definition.layers.size() > 16) definition.layers = new java.util.ArrayList<>(definition.layers.subList(0, 16));
        for (VfxDefinition.Layer layer : definition.layers) sanitize(layer, 0);
    }

    private static void sanitize(VfxDefinition.Layer layer, int depth) {
        if (layer.shader == null) layer.shader = "universal_glow";
        if (layer.shape == null) layer.shape = "ring";
        layer.color = safeColor(layer.color, "#55D8FF");
        layer.color_end = safeColor(layer.color_end, "#FFFFFF");
        layer.start_tick = finiteClamp(layer.start_tick, 0, 1200);
        layer.duration_ticks = finiteClamp(layer.duration_ticks, -1, 1200);
        layer.opacity = finiteClamp(layer.opacity, 0, 1);
        layer.opacity_end = finiteClamp(layer.opacity_end, 0, 1);
        layer.intensity = finiteClamp(layer.intensity, 0, 4);
        layer.scale = finiteClamp(layer.scale, 0, 64);
        layer.scale_end = finiteClamp(layer.scale_end, 0, 64);
        layer.rotation = finiteClamp(layer.rotation, -100000, 100000);
        layer.rotation_speed = finiteClamp(layer.rotation_speed, -1000, 1000);
        layer.animation_speed = finiteClamp(layer.animation_speed, -20, 20);
        layer.noise_strength = finiteClamp(layer.noise_strength, 0, 1);
        layer.move_x = finiteClamp(layer.move_x, -64, 64);
        layer.move_y = finiteClamp(layer.move_y, -64, 64);
        layer.move_z = finiteClamp(layer.move_z, -64, 64);
        if (layer.easing == null) layer.easing = "ease_out";
        if (layer.children == null) layer.children = new java.util.ArrayList<>();
        if (depth >= 3) layer.children.clear();
        if (layer.children.size() > 8) layer.children = new java.util.ArrayList<>(layer.children.subList(0, 8));
        for (VfxDefinition.Layer child : layer.children) sanitize(child, depth + 1);
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
    private static float finiteClamp(float value, float min, float max) {
        return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : min;
    }
}
