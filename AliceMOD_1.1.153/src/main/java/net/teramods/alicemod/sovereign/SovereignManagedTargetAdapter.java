package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.Collection;
import java.util.UUID;

/**
 * Bridge for a mod-owned actor that is not a Minecraft Entity.
 *
 * Implementations must enumerate only actors owned by their own manager and expose a stable
 * identity key that survives object reconstruction. They must never return players or the
 * attacker's own/friendly actors. erase() must remove only the supplied exact actor, and must
 * return true only when the adapter's authoritative manager no longer contains that identity.
 */
public interface SovereignManagedTargetAdapter {
    String adapterId();

    Collection<? extends Target> findTargets(ServerLevel level, Vec3 center, double radius);

    /** Owning artifact for module-wide isolation; override when the manager wraps a shared-library actor. */
    default String ownerSourceJar(Target target) {
        return target == null || target.instance() == null ? ""
                : SovereignModuleIsolation.sourceJarOf(target.instance().getClass());
    }

    /** Owning mod namespace; defaults to this adapter's stable ID. */
    default String ownerNamespace() { return adapterId(); }

    interface Target {
        Object instance();
        String stableIdentityKey();
        Vec3 position();
        default boolean canBeErased(UUID attackerId) { return true; }
        /** Start the shared 60-tick presentation/state-lock period for this exact actor. */
        default void beginErasure(UUID attackerId, int durationTicks) { }
        /** Optional per-tick maintenance of the target's own visual/state lock. */
        default void tickErasure(UUID attackerId, int ageTicks, int durationTicks) { }
        /** Remove this exact logical actor from its owning manager. */
        boolean erase(UUID attackerId);
        /** True while this exact logical identity remains registered in its owning manager. */
        boolean isPresent();
        /**
         * Called only after the manager confirms this exact stable key is absent and its
         * tombstone has been persisted. An adapter may remove the matching renderer/HUD/
         * sound-manager records here; it must not clear entries belonging to other actors.
         */
        default void afterConfirmedErasure(UUID attackerId, String identityToken) { }
    }
}
