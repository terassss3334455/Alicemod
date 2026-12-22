package net.teramods.alicemod.util;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Short-lived attribution from a confirmed Princess projectile erasure to its death message. */
public final class PrincessKillAttribution {
    private static final long LIFETIME_MILLIS = 30_000L;
    private static final ConcurrentHashMap<UUID, Stamp> STAMPS = new ConcurrentHashMap<>();
    private PrincessKillAttribution() { }
    public static void mark(UUID victim, int visualStyle) {
        if (victim == null) return;
        long expiry = System.currentTimeMillis() + LIFETIME_MILLIS;
        STAMPS.put(victim, new Stamp(Math.floorMod(visualStyle, 9), expiry));
        if (STAMPS.size() > 1024) purgeExpired(System.currentTimeMillis());
    }
    /** Consume only a fresh marker so an unrelated later death cannot inherit the old attack. */
    public static int consumeStyle(UUID victim) {
        if (victim == null) return -1;
        long now = System.currentTimeMillis();
        Stamp stamp = STAMPS.remove(victim);
        if (stamp == null || stamp.expiresAt() < now) return -1;
        return stamp.style();
    }
    private static void purgeExpired(long now) {
        STAMPS.entrySet().removeIf(entry -> entry.getValue().expiresAt() < now);
    }
    private record Stamp(int style, long expiresAt) { }
}
