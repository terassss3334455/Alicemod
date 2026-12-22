package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;

/**
 * Opt-in bridge for another mod's documented/public entity lifecycle API.
 * Implementations must honor the target owner's protection/cancellation rules and must not
 * mutate private fields, private collections, class bytes, or JVM instrumentation state.
 * Return REQUESTED only after accepting the request through the owner's documented API. Return REJECTED for owner-side protection/cancellation or an inability to safely perform the request.
 */
public interface SovereignErasureAdapter {
    enum Result { NOT_HANDLED, REQUESTED, REJECTED }

    /** Stable namespaced identifier, e.g. examplemod:entity_lifecycle. */
    String id();

    /** True only for entity types the adapter can handle through its public API. */
    boolean supports(Entity target);

    /** Request terminal removal through the owning mod's documented integration API. */
    Result request(Entity target, ServerLevel level, DamageSource source, SovereignErasureContext context) throws Exception;

    /** Optional notification after AliceMOD independently confirms terminal absence. */
    default void onConfirmed(Entity target, SovereignErasureContext context) throws Exception { }
}
