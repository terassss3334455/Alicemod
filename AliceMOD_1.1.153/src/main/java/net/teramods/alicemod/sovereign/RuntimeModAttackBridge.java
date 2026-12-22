package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Runtime endpoint called by the prelaunch-generated transformers.
 * Attack gates are changed only for the exact current OWN_COMBAT_ATTACK / OWN_ABILITY_ATTACK target.
 * Chestplate wearers are never included in the attack bypass. Separate terminal guards
 * suppress destructive third-party void methods only for a player currently wearing
 * the Nameless Aegis; lifecycle-aware removal checks retain dimension/disconnect flows.
 */
public final class RuntimeModAttackBridge {
    public static final int MODE_BLOCK_TRUE_FOR_OWN_ATTACK = 0;
    public static final int MODE_ALLOW_TRUE_FOR_OWN_ATTACK = 1;
    public static final int MODE_POSITION_BLOCK_TRUE_FOR_OWN_ATTACK = 2;
    public static final int MODE_PACKAGE_ALLOW_FOR_OWN_ATTACK = 3;
    public static final int MODE_PACKAGE_BLOCK_FOR_OWN_ATTACK = 4;

    private static final Set<String> ENTITY_GETTERS = Set.of(
            "getEntity", "getTarget", "getVictim", "getLivingEntity", "getAffectedEntity",
            "getTargetEntity", "getVictimEntity", "getDamagedEntity", "getEntityToDamage",
            "entity", "target", "victim", "livingEntity", "affectedEntity",
            "targetEntity", "victimEntity", "damagedEntity", "entityToDamage"
    );
    private static final Set<String> ENTITY_FIELDS = Set.of(
            "entity", "target", "victim", "livingEntity", "affectedEntity",
            "targetEntity", "victimEntity", "damagedEntity", "entityToDamage"
    );

    private RuntimeModAttackBridge() { }

    /**
     * Returns -1 when the foreign predicate must run normally, otherwise 0/1 is the
     * replacement boolean result. This tri-state keeps unrelated calls untouched.
     */
    public static int decideBooleanOverride(Object[] candidates, int mode) {
        Entity target = SovereignPriorityController.ownedAbilityAttackTarget();
        if (target == null) {
            if (SovereignCrossModDiagnostics.isEnabled()) {
                SovereignCrossModDiagnostics.trace("FOREIGN_GATE", null, "NO_ACTIVE_ALICEMOD_ATTACK_SCOPE",
                        "mode=" + mode + " reason=foreign_gate_was_called_without_owned_attack "
                                + SovereignCrossModDiagnostics.describeCandidates(candidates));
            }
            return -1;
        }
        if (isAegisWearer(target)) {
            if (SovereignCrossModDiagnostics.isEnabled()) {
                SovereignCrossModDiagnostics.trace("FOREIGN_GATE", target, "PROTECTED_TARGET_EXCLUDED",
                        "mode=" + mode + " " + SovereignCrossModDiagnostics.describeCandidates(candidates));
            }
            return -1;
        }

        int result = -1;
        String reason = "candidate_did_not_match_exact_target";
        // Package predicates are rewritten only after static bytecode inspection proved
        // the method is an explicit allow/deny check. Record which package rule fired.
        if (mode == MODE_PACKAGE_ALLOW_FOR_OWN_ATTACK) { result = 1; reason = "identified_package_allowlist_override"; }
        else if (mode == MODE_PACKAGE_BLOCK_FOR_OWN_ATTACK) { result = 0; reason = "identified_package_denylist_override"; }
        else if (mode == MODE_POSITION_BLOCK_TRUE_FOR_OWN_ATTACK) {
            if (matchesExactTargetPosition(candidates, target)) { result = 0; reason = "exact_target_position_ward_bypassed"; }
            else reason = "position_or_level_did_not_match_exact_target";
        } else if (matchesExactTarget(candidates, target)) {
            result = mode == MODE_ALLOW_TRUE_FOR_OWN_ATTACK ? 1 : 0;
            reason = result == 1 ? "exact_target_protection_gate_bypassed" : "exact_target_rejection_gate_bypassed";
        }
        if (SovereignCrossModDiagnostics.isEnabled()) {
            SovereignCrossModDiagnostics.trace("FOREIGN_GATE", target,
                    result == -1 ? "NO_OVERRIDE_FOREIGN_GATE_RAN" : (result == 1 ? "OVERRIDE_TRUE_ALLOW" : "OVERRIDE_FALSE_BLOCK"),
                    "mode=" + mode + " reason=" + reason + " "
                            + SovereignCrossModDiagnostics.describeCandidates(candidates));
        }
        return result;
    }

    /** True only when an explicit terminal operation tries to kill/remove a current chestplate wearer. */
    public static boolean shouldSuppressChestplateTerminal(Object[] candidates) {
        Set<Entity> candidateEntities = findCandidateEntities(candidates);
        for (Entity entity : candidateEntities) {
            if (entity instanceof Player && isAegisWearer(entity)) {
                SovereignCrossModDiagnostics.trace("FOREIGN_TERMINAL", entity, "SUPPRESS_TERMINAL", "chestplate wearer protected");
                return true;
            }
        }
        SovereignCrossModDiagnostics.trace("FOREIGN_TERMINAL", null, "TERMINAL_NOT_SUPPRESSED",
                "candidateEntities=" + candidateEntities.size() + " "
                        + SovereignCrossModDiagnostics.describeCandidates(candidates));
        return false;
    }

    /**
     * Lifecycle-aware guard for a third-party remove/discard method. A normal player-list
     * lifecycle or an authorized dimension transfer remains allowed by NamelessAegisProtection.
     */
    public static boolean shouldSuppressChestplateRemoval(Object[] candidates) {
        Entity.RemovalReason reason = findRemovalReason(candidates);
        Set<Entity> candidateEntities = findCandidateEntities(candidates);
        for (Entity entity : candidateEntities) {
            if (!(entity instanceof Player player) || !isAegisWearer(player)) continue;
            boolean block = reason == null
                    ? NamelessAegisProtection.shouldBlockDirectEntityDeletion(player)
                    : NamelessAegisProtection.shouldBlockEntityRemovalCall(player, reason);
            if (block) {
                SovereignCrossModDiagnostics.trace("FOREIGN_REMOVAL", player, "SUPPRESS_REMOVAL",
                        "reason=" + reason + " lifecycleAware=true");
                return true;
            }
        }
        SovereignCrossModDiagnostics.trace("FOREIGN_REMOVAL", null, "REMOVAL_NOT_SUPPRESSED",
                "reason=" + reason + " candidateEntities=" + candidateEntities.size() + " "
                        + SovereignCrossModDiagnostics.describeCandidates(candidates));
        return false;
    }

    private static boolean isAegisWearer(Entity entity) {
        try { return NamelessAegisProtection.isDeathProtected(entity); }
        catch (Throwable earlyConstructionOrLinkage) { return false; }
    }

    private static boolean matchesExactTarget(Object[] candidates, Entity target) {
        if (candidates == null) return false;
        IdentityHashMap<Object, Boolean> visited = new IdentityHashMap<>();
        int inspected = 0;
        for (Object candidate : candidates) {
            if (candidate == target) return true;
            if (inspected++ >= 32) break;
            if (unwrapsToTarget(candidate, target, visited, 0)) return true;
        }
        return false;
    }

    private static boolean matchesExactTargetPosition(Object[] candidates, Entity target) {
        if (candidates == null || target == null || target.level() == null) return false;
        boolean levelMatches = false;
        Vec3 position = null;
        for (Object candidate : candidates) {
            if (candidate == target.level()) levelMatches = true;
            if (candidate instanceof Vec3 vec) position = vec;
            if (candidate instanceof Entity entity && entity == target) return true;
        }
        if (!levelMatches || position == null) return false;
        try {
            // The ward call is position-based; require the exact target's own world and
            // near-identical position so another ward query in the same tick is unaffected.
            return position.distanceToSqr(target.position()) <= 1.0E-4D;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Set<Entity> findCandidateEntities(Object[] candidates) {
        if (candidates == null || candidates.length == 0) return Set.of();
        Set<Entity> found = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        IdentityHashMap<Object, Boolean> visited = new IdentityHashMap<>();
        int inspected = 0;
        for (Object candidate : candidates) {
            if (inspected++ >= 32) break;
            if (candidate instanceof Entity entity) {
                found.add(entity);
                continue;
            }
            Entity nested = unwrapEntity(candidate, visited, 0);
            if (nested != null) found.add(nested);
        }
        return found;
    }

    private static Entity.RemovalReason findRemovalReason(Object[] candidates) {
        if (candidates == null) return null;
        for (Object candidate : candidates) {
            if (candidate instanceof Entity.RemovalReason reason) return reason;
        }
        return null;
    }

    private static boolean unwrapsToTarget(Object value, Entity target,
                                           IdentityHashMap<Object, Boolean> visited, int depth) {
        if (value == null || value == target) return value == target;
        if (value instanceof Entity) return false;
        Entity nested = unwrapEntity(value, visited, depth);
        return nested == target;
    }

    private static Entity unwrapEntity(Object value, IdentityHashMap<Object, Boolean> visited, int depth) {
        if (value == null || value instanceof Class<?> || value instanceof Level || value instanceof Vec3) return null;
        if (value instanceof Entity entity) return entity;
        if (depth >= 2 || visited.put(value, Boolean.TRUE) != null) return null;

        for (Class<?> type = value.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (String getterName : ENTITY_GETTERS) {
                try {
                    Method getter = type.getDeclaredMethod(getterName);
                    if (getter.getParameterCount() != 0 || Modifier.isStatic(getter.getModifiers())) continue;
                    if (!getter.canAccess(value) && !getter.trySetAccessible()) continue;
                    Object nested = getter.invoke(value);
                    if (nested instanceof Entity entity) return entity;
                    Entity result = unwrapEntity(nested, visited, depth + 1);
                    if (result != null) return result;
                } catch (Throwable ignored) { }
            }
            for (String fieldName : ENTITY_FIELDS) {
                try {
                    Field field = type.getDeclaredField(fieldName);
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    if (!field.canAccess(value) && !field.trySetAccessible()) continue;
                    Object nested = field.get(value);
                    if (nested instanceof Entity entity) return entity;
                    Entity result = unwrapEntity(nested, visited, depth + 1);
                    if (result != null) return result;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }
}
