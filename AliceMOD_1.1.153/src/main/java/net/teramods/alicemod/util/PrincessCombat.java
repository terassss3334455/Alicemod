package net.teramods.alicemod.util;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.entity.NamelessPrincessEntity;
import net.teramods.alicemod.entity.PrincessBlockShardEntity;
import net.teramods.alicemod.entity.ReconstructedKinEntity;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.SovereignErasureService;
import net.teramods.alicemod.sovereign.SovereignDigitalErasureService;
import net.teramods.alicemod.sovereign.SovereignManagedErasureService;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.uecs.UECS;

import java.util.UUID;

/** Server-authoritative faction membership and attack routing for the sovereign Actor. */
public final class PrincessCombat {
    private PrincessCombat() { }

    public static boolean isProtectedFaction(Entity entity) {
        return entity instanceof NamelessPrincessEntity || entity instanceof ReconstructedKinEntity
                || entity instanceof PrincessProjectileEntity || entity instanceof PrincessBlockShardEntity;
    }

    public static boolean isFriendly(Entity attacker, Entity target) {
        if (attacker == null || target == null || attacker == target || isProtectedFaction(target)) return true;
        UUID actorId = attacker instanceof ReconstructedKinEntity kin ? kin.getPrincessUuid()
                : attacker instanceof PrincessProjectileEntity projectile ? projectile.getOwnerActorId()
                : null;
        if (actorId != null) return isFriendlyActor(actorId, target);
        if (target instanceof ReconstructedKinEntity kin && kin.getPrincessUuid() != null
                && attacker.getUUID().equals(kin.getPrincessUuid())) return true;
        return attacker.isAlliedTo(target) || target.isAlliedTo(attacker);
    }

    /** Actor-owned alliance check; the Princess itself has no Entity or UUID lookup in the world. */
    public static boolean isFriendlyActor(UUID actorId, Entity target) {
        if (actorId == null || target == null) return true;
        if (target instanceof NamelessPrincessEntity || target instanceof PrincessBlockShardEntity) return true; // local render/attack carriers
        if (target instanceof ReconstructedKinEntity kin && actorId.equals(kin.getPrincessUuid())) return true;
        if (target instanceof PrincessProjectileEntity projectile && actorId.equals(projectile.getOwnerActorId())) return true;
        return false;
    }

    /** Exact-target erasure independent of the Princess' actor lifecycle. */
    public static boolean erase(Entity target, UUID actorId, boolean transformMob) {
        if (target == null || actorId == null || target.level().isClientSide
                || isFriendlyActor(actorId, target)) return false;
        if (target instanceof net.minecraft.server.level.ServerPlayer player) {
            // The rebuilt Sovereign Cuirass converts Princess attacks into a finite,
            // rapidly-recharging guard load during Survival boss combat. It does not
            // cancel or replace any unrelated damage/neutralization systems.
            if (net.teramods.alicemod.sovereign.SovereignAegisGaugeService.absorbPrincessHit(player, 500)) return true;
            // The player-specific erasure service opens the Princess reconstruction request
            // at attack ingress. It never waits for LivingDeathEvent or logout confirmation.
            return net.teramods.alicemod.sovereign.NamelessPlayerErasureService.begin(player, actorId);
        }
        if (transformMob && target instanceof Mob) queueReconstitution((LivingEntity) target, actorId);
        if (target.level() instanceof ServerLevel level) {
            // The exact-target service opens Princess re-entry before checking whether a
            // protection layer accepts removal. A protected target therefore cannot hold
            // the reconstruction screen waiting for an absence confirmation.
            // Entity and non-Living Entity targets share the blade's exact 60-tick erasure path.
            boolean started = SovereignDigitalErasureService.beginForWorldReentry(level, target, actorId,
                    level.getGameTime(), net.teramods.alicemod.sovereign.SovereignReentryPresentation.PRINCESS);
            boolean joinedExisting = !started && SovereignDigitalErasureService.isActive(target.getUUID())
                    && SovereignDigitalErasureService.markForWorldReentry(target,
                    net.teramods.alicemod.sovereign.SovereignReentryPresentation.PRINCESS);
            if (started || joinedExisting || SovereignErasureService.isPending(target.getUUID())) return true;
            if (target instanceof LivingEntity living && !living.isRemoved()
                    && !NamelessAegisProtection.isDeathProtected(target)) clearReconstitution(living);
            return false;
        }
        boolean erased = SovereignErasureService.eraseEntity(target, actorId);
        if (target.level() instanceof ServerLevel level) {
            boolean terminal = !(target instanceof Player)
                    && SovereignErasureService.confirmedTerminalAbsence(target, level);
            UECS.observeDigitalErasureResult(target, actorId, erased, terminal,
                    level.dimension().location().toString(), level.getGameTime());
        }
        return erased;
    }

    /** Apply the same erasure to a manager-owned actor with no Minecraft Entity wrapper. */
    public static int eraseNearbyManaged(ServerLevel level, Vec3 center, double radius, UUID actorId, int maximum) {
        // Manager-owned targets have no Minecraft Entity wrapper. As soon as an adapter
        // accepts an erasure operation, the managed service opens the same-save Princess
        // re-entry request; no completion/absence proof is used as a gate.
        return SovereignManagedErasureService.beginNearby(level, center, radius, actorId, maximum,
                net.teramods.alicemod.sovereign.SovereignReentryPresentation.PRINCESS);
    }

    /**
     * Generic projectile/attack entry point. The target may be any Minecraft Entity,
     * including non-Living projectiles, display entities, and custom Entity carriers.
     * The erasure service remains server-authoritative and resolves the same exact-target
     * identity/tombstone flow used by the Sovereign Blade.
     */
    public static boolean erase(Entity target, Entity attacker, boolean transformMob) {
        if (target == null || attacker == null) return false;
        UUID actorId = attacker instanceof ReconstructedKinEntity kin && kin.getPrincessUuid() != null
                ? kin.getPrincessUuid()
                : attacker instanceof PrincessProjectileEntity projectile && projectile.getOwnerActorId() != null
                ? projectile.getOwnerActorId()
                : attacker.getUUID();
        return erase(target, actorId, transformMob);
    }

    /** Compatibility overload retained for existing LivingEntity attack callers. */
    public static boolean erase(LivingEntity target, Entity attacker, boolean transformMob) {
        return erase((Entity) target, attacker, transformMob);
    }

    public static final String RECONSTRUCTION_ACTOR_TAG = "AliceMODPrincessReconstructionActor";
    public static final String RECONSTRUCTION_EXPIRES_TAG = "AliceMODPrincessReconstructionExpires";

    private static void queueReconstitution(LivingEntity target, UUID actorId) {
        if (target == null || actorId == null || !(target instanceof Mob) || target.level().isClientSide) return;
        target.getPersistentData().putUUID(RECONSTRUCTION_ACTOR_TAG, actorId);
        long expiry = target.level() instanceof ServerLevel level
                ? level.getServer().getTickCount() + 2L : 0L;
        target.getPersistentData().putLong(RECONSTRUCTION_EXPIRES_TAG, expiry);
    }

    private static void clearReconstitution(LivingEntity target) {
        if (target == null) return;
        target.getPersistentData().remove(RECONSTRUCTION_ACTOR_TAG);
        target.getPersistentData().remove(RECONSTRUCTION_EXPIRES_TAG);
    }

    public static UUID consumeReconstructionSource(LivingEntity target) {
        if (target == null || target.level().isClientSide || !(target instanceof Mob)) return null;
        var data = target.getPersistentData();
        UUID actorId = data.hasUUID(RECONSTRUCTION_ACTOR_TAG) ? data.getUUID(RECONSTRUCTION_ACTOR_TAG) : null;
        long expiry = data.getLong(RECONSTRUCTION_EXPIRES_TAG);
        clearReconstitution(target);
        if (actorId == null || !(target.level() instanceof ServerLevel level)
                || level.getServer().getTickCount() > expiry) return null;
        return actorId;
    }


}
