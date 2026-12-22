package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.NamelessPrincessEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Entity-owned server boss-bar cleanup. It discovers only per-instance
 * ServerBossEvent references on the erased object; it never enumerates or
 * mutates a server-global boss-event registry.
 */
public final class SovereignBossBarLifecycle {
    private static final int MAX_FIELDS = 128;
    private static final int MAX_NESTED_VALUES = 128;
    private static final Set<ServerBossEvent> ERASED_BARS =
            Collections.newSetFromMap(new WeakHashMap<>());

    private SovereignBossBarLifecycle() { }

    public static boolean isErased(ServerBossEvent event) {
        if (event == null) return false;
        synchronized (ERASED_BARS) { return ERASED_BARS.contains(event); }
    }

    /**
     * Removes every ServerBossEvent directly owned by this exact entity instance,
     * plus bars held in its own shallow collection/map fields. The event is tombstoned
     * before players are detached so later addPlayer calls cannot resurrect it.
     */
    public static int removeOwnedBossBars(Entity owner) {
        if (owner == null) return 0;
        // A foreign entity's boss event is owner-managed state. Without an explicit
        // SovereignErasureAdapter confirmation, do not reflect through or mutate it.
        if (!(owner instanceof NamelessPrincessEntity)
                && !owner.getClass().getName().startsWith("net.teramods.alicemod.")) return 0;
        int removed = 0;
        if (owner instanceof NamelessPrincessEntity) {
            removed += removeBossBar(NamelessPrincessAuthority.princessBossBarForErasure());
        }
        Set<ServerBossEvent> found = Collections.newSetFromMap(new IdentityHashMap<>());
        int inspected = 0;
        for (Class<?> type = owner.getClass(); type != null && type != Object.class && inspected < MAX_FIELDS;
             type = type.getSuperclass()) {
            Field[] fields;
            try { fields = type.getDeclaredFields(); }
            catch (Throwable inaccessibleClass) { continue; }
            for (Field field : fields) {
                if (++inspected > MAX_FIELDS) break;
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
                Class<?> fieldType = field.getType();
                if (!BossEvent.class.isAssignableFrom(fieldType)
                        && !Collection.class.isAssignableFrom(fieldType)
                        && !Map.class.isAssignableFrom(fieldType)) continue;
                try {
                    if (!field.trySetAccessible()) continue;
                    Object value = field.get(owner);
                    collect(value, found);
                } catch (Throwable ignored) {
                    // A modded entity may contain an inaccessible field. Continue with the others.
                }
            }
        }
        for (ServerBossEvent bar : found) {
            if (bar == null) continue;
            removed += removeBossBar(bar, owner);
        }
        if (removed > 0) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_BOSSBAR] erased {} boss bar(s) owned by {} ({})",
                    removed, owner.getUUID(), owner.getType());
        }
        return removed;
    }

    /** A fresh server session or newly established Princess Actor may reuse its static bar. */
    public static void restoreBossBar(ServerBossEvent bar) {
        if (bar == null) return;
        synchronized (ERASED_BARS) { ERASED_BARS.remove(bar); }
    }

    /** Tombstones and hides a known server boss bar, allowing only this removal path to clear it. */
    public static int removeBossBar(ServerBossEvent bar) {
        return removeBossBar(bar, null);
    }

    private static int removeBossBar(ServerBossEvent bar, Entity owner) {
        if (bar == null) return 0;
        synchronized (ERASED_BARS) { ERASED_BARS.add(bar); }
        try {
            for (ServerPlayer player : new ArrayList<>(bar.getPlayers())) {
                try { bar.removePlayer(player); } catch (Throwable ignoredPlayer) { }
            }
            try { bar.removeAllPlayers(); } catch (Throwable ignoredAll) { }
            try { bar.setVisible(false); } catch (Throwable ignoredVisible) { }
            return 1;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("[SOVEREIGN_BOSSBAR] cleanup failed owner={} bar={}: {}",
                    owner == null ? "explicit" : owner.getUUID(), bar.getClass().getName(), failure.toString());
            return 0;
        }
    }

    private static void collect(Object value, Set<ServerBossEvent> output) {
        if (value == null || output.size() >= MAX_NESTED_VALUES) return;
        if (value instanceof ServerBossEvent event) {
            output.add(event);
            return;
        }
        if (value instanceof Collection<?> collection) {
            int visited = 0;
            for (Object element : collection) {
                if (visited++ >= MAX_NESTED_VALUES || output.size() >= MAX_NESTED_VALUES) break;
                if (element instanceof ServerBossEvent event) output.add(event);
            }
            return;
        }
        if (value instanceof Map<?, ?> map) {
            int visited = 0;
            for (Object element : map.values()) {
                if (visited++ >= MAX_NESTED_VALUES || output.size() >= MAX_NESTED_VALUES) break;
                if (element instanceof ServerBossEvent event) output.add(event);
            }
        }
    }
}
