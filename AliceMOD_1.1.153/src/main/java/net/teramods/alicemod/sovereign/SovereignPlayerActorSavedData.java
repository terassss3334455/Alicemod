package net.teramods.alicemod.sovereign;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.teramods.alicemod.sovereign.actor.SovereignPlayerActorRuntime;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * World-persistent canonical registry of player Actor snapshots. Stored in the overworld
 * so the stable actor identity survives dimension changes, respawns, and reconnects.
 * The registry intentionally does not replace vanilla player.dat or duplicate inventory.
 */
public final class SovereignPlayerActorSavedData extends SavedData {
    private static final String DATA_NAME = "alicemod_sovereign_player_actors";
    private static final int MAX_ACTORS = 4096;
    private final Map<UUID, SovereignPlayerActorRuntime.Snapshot> actors = new LinkedHashMap<>();

    private SovereignPlayerActorSavedData() { }

    public static SovereignPlayerActorSavedData get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(
                SovereignPlayerActorSavedData::load, SovereignPlayerActorSavedData::new, DATA_NAME);
    }

    private static SovereignPlayerActorSavedData load(CompoundTag tag) {
        SovereignPlayerActorSavedData data = new SovereignPlayerActorSavedData();
        ListTag list = tag.getList("Actors", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && i < MAX_ACTORS; i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.hasUUID("PlayerId")) continue;
            try {
                UUID id = item.getUUID("PlayerId");
                SovereignPlayerActorRuntime.Snapshot state = new SovereignPlayerActorRuntime.Snapshot(
                        id, item.getString("Dimension"),
                        item.getDouble("X"), item.getDouble("Y"), item.getDouble("Z"),
                        item.getDouble("VX"), item.getDouble("VY"), item.getDouble("VZ"),
                        item.getFloat("Yaw"), item.getFloat("Pitch"),
                        item.getFloat("Health"), item.getFloat("MaxHealth"), item.getFloat("Absorption"),
                        item.getInt("Food"), item.getFloat("Saturation"), item.getInt("Air"),
                        item.getInt("SelectedSlot"), item.getInt("FireTicks"), item.getInt("FrozenTicks"),
                        item.getBoolean("OnGround"), item.getBoolean("Sprinting"), item.getBoolean("Sneaking"),
                        item.getBoolean("Flying"), item.getBoolean("MayFly"), item.getFloat("FlyingSpeed"),
                        item.getBoolean("NoGravity"), item.getBoolean("Invulnerable"), item.getBoolean("Alive"),
                        item.getBoolean("Divine"), item.getBoolean("VitalitySuppressed"), false,
                        item.getLong("LogicalTick"), item.getLong("LastActionTick"),
                        item.getString("LastAction"), item.hasUUID("CombatTarget") ? item.getUUID("CombatTarget") : null);
                data.actors.put(id, state);
            } catch (RuntimeException ignored) {
                // An individual malformed Actor record must not invalidate the world/player save.
            }
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        actors.values().stream()
                .sorted(Comparator.comparing(state -> state.playerId().toString()))
                .limit(MAX_ACTORS)
                .forEach(state -> {
                    CompoundTag item = new CompoundTag();
                    item.putUUID("PlayerId", state.playerId());
                    item.putString("Dimension", state.dimension());
                    item.putDouble("X", state.x()); item.putDouble("Y", state.y()); item.putDouble("Z", state.z());
                    item.putDouble("VX", state.velocityX()); item.putDouble("VY", state.velocityY()); item.putDouble("VZ", state.velocityZ());
                    item.putFloat("Yaw", state.yaw()); item.putFloat("Pitch", state.pitch());
                    item.putFloat("Health", state.health()); item.putFloat("MaxHealth", state.maxHealth());
                    item.putFloat("Absorption", state.absorption()); item.putInt("Food", state.foodLevel());
                    item.putFloat("Saturation", state.saturation()); item.putInt("Air", state.airSupply());
                    item.putInt("SelectedSlot", state.selectedSlot()); item.putInt("FireTicks", state.fireTicks());
                    item.putInt("FrozenTicks", state.frozenTicks());
                    item.putBoolean("OnGround", state.onGround()); item.putBoolean("Sprinting", state.sprinting());
                    item.putBoolean("Sneaking", state.sneaking()); item.putBoolean("Flying", state.flying());
                    item.putBoolean("MayFly", state.mayFly()); item.putFloat("FlyingSpeed", state.flyingSpeed());
                    item.putBoolean("NoGravity", state.noGravity());
                    item.putBoolean("Invulnerable", state.invulnerable()); item.putBoolean("Alive", state.alive());
                    item.putBoolean("Divine", state.divineMode()); item.putBoolean("VitalitySuppressed", state.vitalitySuppressed());
                    item.putLong("LogicalTick", state.logicalTick()); item.putLong("LastActionTick", state.lastActionTick());
                    item.putString("LastAction", state.lastAction());
                    if (state.combatTarget() != null) item.putUUID("CombatTarget", state.combatTarget());
                    list.add(item);
                });
        tag.put("Actors", list);
        return tag;
    }

    public SovereignPlayerActorRuntime.Snapshot get(UUID playerId) {
        return playerId == null ? null : actors.get(playerId);
    }

    public void put(SovereignPlayerActorRuntime.Snapshot state, boolean persistNow) {
        if (state == null) return;
        actors.put(state.playerId(), state);
        if (actors.size() > MAX_ACTORS) pruneOffline();
        if (persistNow) setDirty();
    }

    public int size() { return actors.size(); }

    private void pruneOffline() {
        ArrayList<UUID> removable = new ArrayList<>();
        for (Map.Entry<UUID, SovereignPlayerActorRuntime.Snapshot> entry : actors.entrySet()) {
            if (!entry.getValue().online()) removable.add(entry.getKey());
            if (actors.size() - removable.size() <= MAX_ACTORS) break;
        }
        for (UUID id : removable) actors.remove(id);
    }
}
