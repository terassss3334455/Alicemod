package net.teramods.alicemod.sovereign.actor;

import java.util.UUID;

/**
 * Canonical, Minecraft-independent state model for online player Actors.
 *
 * This record deliberately contains no Entity, Player, Level, health/death callback,
 * inventory, renderer, or network object. A Forge adapter submits validated input
 * proposals and mirrors the committed snapshot to ServerPlayer for vanilla protocol
 * and interaction compatibility. The Actor UUID is the stable player UUID and does
 * not change across logout, respawn, or dimension transfer.
 */
public final class SovereignPlayerActorRuntime {
    private SovereignPlayerActorRuntime() { }

    public record Snapshot(
            UUID playerId,
            String dimension,
            double x, double y, double z,
            double velocityX, double velocityY, double velocityZ,
            float yaw, float pitch,
            float health, float maxHealth, float absorption,
            int foodLevel, float saturation, int airSupply,
            int selectedSlot, int fireTicks, int frozenTicks,
            boolean onGround, boolean sprinting, boolean sneaking, boolean flying,
            boolean mayFly, float flyingSpeed, boolean noGravity,
            boolean invulnerable, boolean alive, boolean divineMode,
            boolean vitalitySuppressed, boolean online,
            long logicalTick, long lastActionTick,
            String lastAction, UUID combatTarget) {
        public Snapshot {
            if (playerId == null) throw new IllegalArgumentException("Player Actor UUID is required");
            if (dimension == null || dimension.isBlank()) dimension = "minecraft:overworld";
            if (!finite(x)) x = 0.0D;
            if (!finite(y)) y = 64.0D;
            if (!finite(z)) z = 0.0D;
            velocityX = clampFinite(velocityX, -16.0D, 16.0D);
            velocityY = clampFinite(velocityY, -16.0D, 16.0D);
            velocityZ = clampFinite(velocityZ, -16.0D, 16.0D);
            if (!Float.isFinite(yaw)) yaw = 0.0F;
            if (!Float.isFinite(pitch)) pitch = 0.0F;
            pitch = Math.max(-90.0F, Math.min(90.0F, pitch));
            maxHealth = finitePositive(maxHealth, 20.0F);
            health = Math.max(0.0F, Math.min(maxHealth, finitePositive(health, maxHealth)));
            absorption = Math.max(0.0F, finitePositive(absorption, 0.0F));
            foodLevel = Math.max(0, Math.min(20, foodLevel));
            saturation = Math.max(0.0F, Math.min(20.0F, Float.isFinite(saturation) ? saturation : 0.0F));
            airSupply = Math.max(0, Math.min(300, airSupply));
            selectedSlot = Math.max(0, Math.min(8, selectedSlot));
            flyingSpeed = Float.isFinite(flyingSpeed) ? Math.max(0.0F, Math.min(1.0F, flyingSpeed)) : 0.05F;
            fireTicks = Math.max(0, Math.min(1_000_000, fireTicks));
            frozenTicks = Math.max(0, Math.min(1_000_000, frozenTicks));
            logicalTick = Math.max(0L, logicalTick);
            lastActionTick = Math.max(0L, Math.min(logicalTick, lastActionTick));
            lastAction = sanitizeAction(lastAction);
            if (divineMode) {
                vitalitySuppressed = true;
                health = maxHealth;
                foodLevel = 20;
                saturation = 20.0F;
                airSupply = 300;
                fireTicks = 0;
                frozenTicks = 0;
                alive = true;
                invulnerable = true;
            }
        }

        public Snapshot withOnline(boolean value) {
            return new Snapshot(playerId, dimension, x, y, z, velocityX, velocityY, velocityZ,
                    yaw, pitch, health, maxHealth, absorption, foodLevel, saturation, airSupply,
                    selectedSlot, fireTicks, frozenTicks, onGround, sprinting, sneaking, flying,
                    mayFly, flyingSpeed, noGravity, invulnerable, alive, divineMode, vitalitySuppressed, value,
                    logicalTick, lastActionTick, lastAction, combatTarget);
        }

        public Snapshot withAction(String action, UUID target, long tick) {
            return new Snapshot(playerId, dimension, x, y, z, velocityX, velocityY, velocityZ,
                    yaw, pitch, health, maxHealth, absorption, foodLevel, saturation, airSupply,
                    selectedSlot, fireTicks, frozenTicks, onGround, sprinting, sneaking, flying,
                    mayFly, flyingSpeed, noGravity, invulnerable, alive, divineMode, vitalitySuppressed, online,
                    Math.max(logicalTick, tick), Math.max(0L, tick), action, target);
        }

        public Snapshot withTransform(String nextDimension, double nextX, double nextY, double nextZ,
                                      double vx, double vy, double vz, float nextYaw, float nextPitch,
                                      long tick) {
            return new Snapshot(playerId, nextDimension, nextX, nextY, nextZ, vx, vy, vz,
                    nextYaw, nextPitch, health, maxHealth, absorption, foodLevel, saturation, airSupply,
                    selectedSlot, fireTicks, frozenTicks, onGround, sprinting, sneaking, flying,
                    mayFly, flyingSpeed, noGravity, invulnerable, alive, divineMode, vitalitySuppressed, online,
                    tick, lastActionTick, lastAction, combatTarget);
        }
    }

    /** Build a normalized state candidate. Movement bounds are checked by the Forge adapter. */
    public static Snapshot commit(Snapshot previous, Snapshot proposal) {
        if (proposal == null) return previous;
        if (previous == null) return proposal;
        if (!previous.playerId().equals(proposal.playerId()))
            throw new IllegalArgumentException("Player Actor identity cannot change");
        return proposal;
    }

    private static boolean finite(double value) { return Double.isFinite(value) && Math.abs(value) < 30_000_000.0D; }
    private static double clampFinite(double value, double min, double max) {
        if (!Double.isFinite(value)) return 0.0D;
        return Math.max(min, Math.min(max, value));
    }
    private static float finitePositive(float value, float fallback) {
        return Float.isFinite(value) && value >= 0.0F ? value : fallback;
    }
    private static String sanitizeAction(String value) {
        if (value == null || value.isBlank()) return "IDLE";
        String cleaned = value.replaceAll("[^A-Za-z0-9_:. -]", "_");
        return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
    }
}
