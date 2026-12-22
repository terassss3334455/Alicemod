package net.teramods.alicemod.sovereign;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.teramods.alicemod.mixin.SovereignEntityLevelCallbackAccessor;
import net.teramods.alicemod.uecs.UecsEntityIntegrity;

/**
 * Compatibility facade for older Sovereign call sites.
 *
 * Damage and removal always use the public Minecraft lifecycle. The former reflective
 * health/defense-field probing and direct actuallyHurt invocation are intentionally not
 * used: a target's owner must remain in control of its own health and protection rules.
 */
public final class SovereignUniversalAttackEngine {
    private SovereignUniversalAttackEngine() { }

    /** @deprecated Defensive state is owned by the target; this compatibility method is inert. */
    @Deprecated
    public static void prepareTarget(Entity target) {
        // Intentionally no-op. Do not clear target-owned defense, immunity, or capability data.
    }

    /** @deprecated Uses only the ordinary LivingEntity hurt entry point. */
    @Deprecated
    public static boolean applyTerminalDamage(LivingEntity target, DamageSource source, float amount) {
        if (!validScopedDamageTarget(target, source, amount)) return false;
        return target.hurt(source, amount);
    }

    /** @deprecated Uses only the ordinary LivingEntity hurt entry point. */
    @Deprecated
    public static boolean applyDirectDamage(LivingEntity target, DamageSource source, float amount) {
        if (!validScopedDamageTarget(target, source, amount)) return false;
        return target.hurt(source, amount);
    }

    /** @deprecated Direct health assignment is deliberately disabled; use SovereignDamageSystem. */
    @Deprecated
    public static void forceHealthZero(LivingEntity target) {
        // Intentionally no-op. Death must be entered through hurt()/die() and owner hooks.
    }

    /** @deprecated Requests the normal KILLED lifecycle for one authorized exact instance. */
    @Deprecated
    public static boolean removeNonPlayerTarget(Entity target) {
        return removeThroughVanillaLifecycle(target, Entity.RemovalReason.KILLED);
    }

    /** @deprecated Requests the normal DISCARD lifecycle for one authorized exact instance. */
    @Deprecated
    public static boolean discardNonPlayerTarget(Entity target) {
        return removeThroughVanillaLifecycle(target, Entity.RemovalReason.DISCARDED);
    }

    private static boolean validScopedDamageTarget(LivingEntity target, DamageSource source, float amount) {
        return target != null && source != null && !(target instanceof Player)
                && Float.isFinite(amount) && amount > 0.0F
                && SovereignPriorityController.isOwnedCombatAttack(target)
                && SovereignPriorityController.isFinalizing(target)
                && SovereignErasureService.isAuthorizedForRemoval(target)
                && target.level() instanceof net.minecraft.server.level.ServerLevel level
                && level.getServer() != null && level.getServer().isSameThread();
    }

    private static boolean removeThroughVanillaLifecycle(Entity target, Entity.RemovalReason reason) {
        if (target == null || target instanceof Player || reason == null
                || !SovereignPriorityController.isFinalizing(target)
                || !SovereignErasureService.isAuthorizedForRemoval(target)
                || !(target.level() instanceof net.minecraft.server.level.ServerLevel level)
                || level.getServer() == null || !level.getServer().isSameThread()) return false;
        if (target.getRemovalReason() == null) {
            if (reason == Entity.RemovalReason.KILLED) target.remove(reason);
            else target.discard();
        }
        return UecsEntityIntegrity.isTerminalRemovalFlagged(target);
    }

    /**
     * Replays only the exact object's vanilla level-removal callback after its terminal
     * reason is already committed. It never calls remove/discard or writes any manager index.
     */
    public static boolean retryEntityIndexDetach(Entity target, boolean replayCallback) {
        if (target == null || target instanceof Player
                || !SovereignPriorityController.isFinalizing(target)
                || !(target.level() instanceof net.minecraft.server.level.ServerLevel level)
                || !UecsEntityIntegrity.isTerminalRemovalFlagged(target)) return false;

        Entity.RemovalReason reason = target.getRemovalReason();
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) return false;
        SovereignBossBarLifecycle.removeOwnedBossBars(target);

        if (replayCallback && UecsEntityIntegrity.isExactObjectStillIndexed(target, level)) {
            try {
                EntityInLevelCallback callback = ((SovereignEntityLevelCallbackAccessor)(Object) target)
                        .alicemod$getLevelCallback();
                if (callback != null && callback != EntityInLevelCallback.NULL) callback.onRemove(reason);
            } catch (Throwable unavailableOrRejected) {
                // Another lifecycle callback may already have detached this exact object.
            }
        }
        return UecsEntityIntegrity.confirmsTerminalRemoval(target, level);
    }

    /** Whether the exact entity currently belongs to an AliceMOD attack/finalization frame. */
    public static boolean isOwnedTarget(Entity target) {
        return target != null && (SovereignPriorityController.isOwnedCombatAttack(target)
                || SovereignPriorityController.isFinalizing(target));
    }
}
