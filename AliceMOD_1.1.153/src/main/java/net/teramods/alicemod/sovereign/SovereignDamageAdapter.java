package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Opt-in public integration for entities whose owner mod does not use LivingEntity health.
 * APPLIED means the adapter has applied the request through its documented API and verified
 * the owner-managed health/death state. Implementations must not use reflection into private
 * fields, rewrite class bytes, or change JVM instrumentation.
 */
public interface SovereignDamageAdapter {
    enum Result { NOT_HANDLED, APPLIED, REJECTED }

    /** Stable namespaced identifier, e.g. examplemod:custom_health. */
    String id();

    /**
     * True only for entity classes the adapter owns and can safely handle. When true,
     * APPLIED is required for success and REJECTED is authoritative; NOT_HANDLED from
     * a supporting adapter is treated as rejection to prevent fallback around owner rules.
     */
    boolean supports(Entity target);

    /** Apply non-terminal damage and independently verify the owner-managed health result. */
    Result applyDamage(LivingEntity target, Entity attacker, ServerLevel level,
                       DamageSource source, float amount) throws Exception;

    /** Optional owner-specific terminal death request; default is not handled. */
    default Result applyDeath(LivingEntity target, Entity attacker, ServerLevel level,
                              DamageSource source, float amount) throws Exception {
        return Result.NOT_HANDLED;
    }
}
