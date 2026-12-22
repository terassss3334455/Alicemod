package net.teramods.alicemod.uecs;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.mixin.NamelessAegisRemovalReasonAccessorMixin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Exact-target state attestation. No single death flag, health value, removal event,
 * or lookup is accepted as proof by itself. This is deliberately event-driven and
 * never scans the world or arbitrary heap objects.
 */
public final class UecsEntityIntegrity {
    private UecsEntityIntegrity() { }

    public static boolean confirmsTerminalRemoval(Entity entity, ServerLevel level) {
        // Verification is deliberately valid after the mutation scope has closed. The
        // finalizer scope authorizes changes; it must not be required to observe their result.
        if (entity == null || level == null || entity instanceof Player || entity.level() != level) return false;

        RemovalReason reason = rawRemovalReason(entity);
        boolean terminalReason = reason == RemovalReason.KILLED || reason == RemovalReason.DISCARDED;
        // The mappings must be truly empty. A different object occupying either
        // identity key is a rebound/recreation, not proof that the target is gone.
        Entity numericEntry = level.getEntity(entity.getId());
        Entity uuidEntry = level.getEntity(entity.getUUID());
        // A numeric entity id may be reused by a different entity after this exact
        // instance has left the lookup. That does not mean the old instance remains
        // registered. UUID rebinding is different: it represents a same-identity
        // reappearance and must still be treated as pending.
        return terminalReason && !entity.isAddedToWorld()
                && numericEntry != entity && uuidEntry == null;
    }

    /** True only when a terminal removal reason was recorded on this exact instance. */
    public static boolean isTerminalRemovalFlagged(Entity entity) {
        if (entity == null || entity instanceof Player) return false;
        RemovalReason reason = rawRemovalReason(entity);
        return reason == RemovalReason.KILLED || reason == RemovalReason.DISCARDED;
    }

    /** Whether either vanilla lookup still resolves to this exact object. */
    public static boolean isExactObjectStillIndexed(Entity entity, ServerLevel level) {
        if (entity == null || level == null) return false;
        return level.getEntity(entity.getId()) == entity || level.getEntity(entity.getUUID()) == entity;
    }

    private static RemovalReason rawRemovalReason(Entity entity) {
        if (entity == null) return null;
        try {
            return ((NamelessAegisRemovalReasonAccessorMixin)(Object)entity).alicemod$getRemovalReasonRaw();
        } catch (Throwable unavailable) {
            try { return entity.getRemovalReason(); } catch (Throwable ignored) { return null; }
        }
    }

    /** Returns a privacy-safe, exact-target snapshot for execution evidence and diagnostics. */
    public static String snapshot(Entity entity, ServerLevel level) {
        if (entity == null || level == null) return "STATE_ATTEST unavailable";
        try {
            Entity numericEntry = level.getEntity(entity.getId());
            Entity uuidEntry = level.getEntity(entity.getUUID());
            boolean byId = numericEntry == entity;
            boolean byUuid = uuidEntry == entity;
            RemovalReason reason = rawRemovalReason(entity);
            boolean removed = reason != null;
            boolean added = entity.isAddedToWorld();
            String life = "non_living";
            String health = "n/a";
            boolean inconsistent = false;
            List<String> conflicts = new ArrayList<>(4);
            if (entity instanceof LivingEntity living) {
                float hp = living.getHealth();
                boolean alive = living.isAlive();
                boolean dying = living.isDeadOrDying();
                health = Float.isFinite(hp) ? String.format(Locale.ROOT, "%.3f", hp) : "non_finite";
                life = "alive=" + alive + ",dying=" + dying;
                if (!Float.isFinite(hp) || hp < 0.0F) {
                    // Custom entities often invalidate virtual HP after their terminal flag is set.
                    // Keep the diagnostic value, but do not let post-removal NaN mask the actual
                    // registry-detach state being checked here.
                    if (!removed) conflicts.add("invalid_health");
                }
                if (hp > 0.0F && dying) conflicts.add("positive_health_but_dying");
                if (hp > 0.0F && !alive && !dying && !removed)
                    conflicts.add("positive_health_but_not_alive");
                if (hp <= 0.0F && alive) conflicts.add("zero_health_but_alive");
                if (hp <= 0.0F && !dying && !removed) conflicts.add("zero_health_without_death_state");
                if (removed && alive) conflicts.add("removed_but_alive");
            }
            if (byId != byUuid) conflicts.add("numeric_uuid_index_disagreement");
            // A different entity occupying the old numeric id is valid id reuse, not
            // stale registration. Keep it visible in the diagnostic owner field below.
            if (uuidEntry != null && uuidEntry != entity) conflicts.add("uuid_rebound_to_other_object");
            if (removed && (byId || byUuid || added)) conflicts.add("removed_but_still_registered");
            if (!removed && numericEntry == null && uuidEntry == null)
                conflicts.add("not_removed_but_missing_from_both_indexes");

            String playerList = "n/a";
            if (entity instanceof ServerPlayer player) {
                playerList = Boolean.toString(level.getServer().getPlayerList().getPlayer(player.getUUID()) == player);
            }
            inconsistent = !conflicts.isEmpty();
            String className = entity.getClass().getName();
            if (className.length() > 160) className = className.substring(0, 160);
            return "STATE_ATTEST verdict=" + (inconsistent ? "CONTRADICTORY" : "CONSISTENT_SNAPSHOT")
                    + " type=" + entity.getType().toString()
                    + " class=" + className
                    + " uuid=" + entity.getUUID()
                    + " entityId=" + entity.getId()
                    + " dimension=" + level.dimension().location()
                    + " life={" + life + "} health=" + health
                    + " invulnerable=" + entity.isInvulnerable()
                    + " removed=" + removed + " addedToWorld=" + added
                    + " removalReason=" + (reason == null ? "unknown" : reason.name())
                    + " byNumericId=" + byId + " byUuid=" + byUuid
                    + " numericEntry=" + (numericEntry == null ? "missing" : numericEntry == entity ? "same" : "other")
                    + " numericEntryUuid=" + (numericEntry == null ? "n/a" : numericEntry.getUUID())
                    + " uuidEntry=" + (uuidEntry == null ? "missing" : uuidEntry == entity ? "same" : "other")
                    + " playerListIdentity=" + playerList
                    + " conflicts=" + (conflicts.isEmpty() ? "none" : String.join(",", conflicts));
        } catch (Throwable failure) {
            return "STATE_ATTEST unavailable=" + failure.getClass().getSimpleName();
        }
    }
}
