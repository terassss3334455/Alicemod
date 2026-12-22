package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.Entity;

/** Target-scoped arbitration for AliceMOD's own combat and terminal state transitions. */
public final class SovereignPriorityController {
    public enum Priority {
        FOREIGN_DEFAULT(0), OWN_COMBAT_ATTACK(450), OWN_ABILITY_ATTACK(500), OWN_PROTECTION(900), SERVER_FINAL_STATE(1000);
        private final int rank;
        Priority(int rank) { this.rank = rank; }
        public int rank() { return rank; }
    }

    private static final ThreadLocal<Frame> CURRENT = new ThreadLocal<>();
    private SovereignPriorityController() { }
    private record Frame(Entity target, Priority priority, double intendedDamage, Frame previous) { }

    public static Scope enter(Entity target, Priority priority) {
        return enter(target, priority, Double.NaN);
    }

    /** Own a single target and retain the requested pre-modifier amount for event restoration. */
    public static Scope enter(Entity target, Priority priority, double intendedDamage) {
        if (target == null || priority == null) throw new IllegalArgumentException("target and priority are required");
        Frame previous = CURRENT.get();
        CURRENT.set(new Frame(target, priority, intendedDamage, previous));
        return new Scope(previous);
    }

    public static boolean owns(Entity target, Priority minimum) {
        if (target == null || minimum == null) return false;
        for (Frame frame = CURRENT.get(); frame != null; frame = frame.previous()) {
            if (frame.target() == target && frame.priority().rank() >= minimum.rank()) return true;
        }
        return false;
    }

    public static boolean isFinalizing(Entity target) {
        return owns(target, Priority.SERVER_FINAL_STATE);
    }

    /** Terminal annihilation scope; only this scope raises damage to terminal magnitude. */
    public static boolean isOwnedAbilityAttack(Entity target) {
        if (target == null) return false;
        for (Frame frame = CURRENT.get(); frame != null; frame = frame.previous()) {
            if (frame.target() == target && frame.priority() == Priority.OWN_ABILITY_ATTACK) return true;
        }
        return false;
    }

    /** Normal Alice combat plus terminal annihilation, both bound to one exact target. */
    public static boolean isOwnedCombatAttack(Entity target) {
        if (target == null) return false;
        for (Frame frame = CURRENT.get(); frame != null; frame = frame.previous()) {
            if (frame.target() == target && (frame.priority() == Priority.OWN_COMBAT_ATTACK
                    || frame.priority() == Priority.OWN_ABILITY_ATTACK)) return true;
        }
        return false;
    }

    /** Exact target whose own attack/erasure frame is currently active on this thread. */
    public static Entity ownedAbilityAttackTarget() {
        for (Frame frame = CURRENT.get(); frame != null; frame = frame.previous()) {
            if (frame.priority() == Priority.OWN_ABILITY_ATTACK || frame.priority() == Priority.OWN_COMBAT_ATTACK)
                return frame.target();
        }
        return null;
    }

    /** Requested amount for the exact currently owned target, or NaN when no amount was supplied. */
    public static double ownedAttackIntendedDamage(Entity target) {
        if (target == null) return Double.NaN;
        for (Frame frame = CURRENT.get(); frame != null; frame = frame.previous()) {
            if (frame.target() == target && (frame.priority() == Priority.OWN_COMBAT_ATTACK
                    || frame.priority() == Priority.OWN_ABILITY_ATTACK)) return frame.intendedDamage();
        }
        return Double.NaN;
    }

    public static boolean hasOwnedScope() { return CURRENT.get() != null; }

    /** Stable, privacy-safe description of every active nested arbitration frame for debug logs. */
    public static String debugScopeSnapshot() {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        for (Frame frame = CURRENT.get(); frame != null; frame = frame.previous()) {
            if (depth++ > 0) out.append(" <- ");
            Entity target = frame.target();
            out.append(frame.priority()).append("{target=")
                    .append(target == null ? "none" : target.getType() + "/" + target.getUUID())
                    .append(",damage=");
            double damage = frame.intendedDamage();
            out.append(Double.isFinite(damage) ? damage : "unspecified").append('}');
        }
        return depth == 0 ? "none" : out.toString();
    }

    /** Exact target currently protected by AliceMOD's highest-priority finalization scope. */
    public static Entity finalizationTarget() {
        for (Frame frame = CURRENT.get(); frame != null; frame = frame.previous()) {
            if (frame.priority().rank() >= Priority.SERVER_FINAL_STATE.rank()) return frame.target();
        }
        return null;
    }

    public static final class Scope implements AutoCloseable {
        private final Frame previous;
        private boolean closed;
        private Scope(Frame previous) { this.previous = previous; }
        @Override public void close() {
            if (closed) return;
            closed = true;
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
        }
    }
}
