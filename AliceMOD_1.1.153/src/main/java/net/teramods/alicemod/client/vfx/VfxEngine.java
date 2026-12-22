package net.teramods.alicemod.client.vfx;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Client-only effect scheduler. Network messages carry small numeric cues; geometry stays client-side. */
public final class VfxEngine {
    public static final int MAX_ACTIVE_EFFECTS = 128;
    private static final List<ActiveEffect> ACTIVE = new ArrayList<>();
    private static long clientTick;

    private VfxEngine() {}

    public static synchronized boolean play(String definitionId, Vec3 position, Vec3 end,
                                             float scale, float rotation, int seed) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || definitionId == null || position == null) return false;
        VfxDefinition definition = VfxDefinitionManager.INSTANCE.get(definitionId);
        if (definition == null) return false;
        if (ACTIVE.size() >= MAX_ACTIVE_EFFECTS) {
            ACTIVE.remove(0); // Oldest cue is discarded; gameplay and newer high-priority cues are preserved.
        }
        Vec3 safeEnd = end == null ? position : end;
        ACTIVE.add(new ActiveEffect(definitionId, position, safeEnd,
                clamp(scale, .05F, 128.0F), finite(rotation), seed, clientTick, definition.duration_ticks));
        return true;
    }

    public static void playCue(int networkId, double x, double y, double z,
                               double endX, double endY, double endZ,
                               float scale, float rotation, int seed) {
        String id = VfxDefinitionManager.INSTANCE.idForNetworkCue(networkId);
        if (id == null) return;
        play(id, new Vec3(x, y, z), new Vec3(endX, endY, endZ), scale, rotation, seed);
    }

    public static synchronized void tick() {
        clientTick++;
        ACTIVE.removeIf(effect -> clientTick - effect.createdTick >= effect.durationTicks);
        if (Minecraft.getInstance().level == null) ACTIVE.clear();
    }

    public static synchronized List<ActiveEffect> snapshot() { return List.copyOf(ACTIVE); }
    public static long clientTick() { return clientTick; }

    public static synchronized void clear() {
        ACTIVE.clear();
        clientTick = 0;
    }

    private static float clamp(float value, float min, float max) {
        return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : min;
    }
    private static float finite(float value) { return Float.isFinite(value) ? value : 0.0F; }

    public record ActiveEffect(String definitionId, Vec3 position, Vec3 end,
                                float scale, float rotation, int seed,
                                long createdTick, int durationTicks) {}
}
