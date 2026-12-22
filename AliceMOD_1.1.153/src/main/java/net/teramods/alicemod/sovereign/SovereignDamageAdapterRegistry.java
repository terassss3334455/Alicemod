package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Public-API-only bridge for custom health and death models. */
public final class SovereignDamageAdapterRegistry {
    public enum Outcome { NOT_HANDLED, APPLIED, REJECTED }

    private static final Map<String, SovereignDamageAdapter> ADAPTERS = new ConcurrentHashMap<>();

    private SovereignDamageAdapterRegistry() { }

    public static void register(String ownerModId, SovereignDamageAdapter adapter) {
        if (ownerModId == null || !ownerModId.matches("[a-z0-9_.-]{1,64}"))
            throw new IllegalArgumentException("Invalid adapter owner mod id");
        if (adapter == null || adapter.id() == null
                || !adapter.id().matches("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,96}"))
            throw new IllegalArgumentException("Adapter id must be namespaced");
        if (!adapter.id().startsWith(ownerModId + ":"))
            throw new IllegalArgumentException("Adapter id namespace must match owner mod id");
        SovereignDamageAdapter previous = ADAPTERS.putIfAbsent(adapter.id(), adapter);
        if (previous != null && previous != adapter)
            throw new IllegalStateException("Duplicate AliceMOD damage adapter: " + adapter.id());
    }

    /**
     * An owner adapter is authoritative for targets it supports. REJECTED never falls
     * through to vanilla hurt(), so an owner-side protection decision cannot be bypassed.
     */
    public static Outcome applyDamage(LivingEntity target, Entity attacker, ServerLevel level,
                                      DamageSource source, float amount) {
        return invoke(target, adapter -> adapter.applyDamage(target, attacker, level, source, amount));
    }

    /** Same fail-closed rule for owner-managed death. */
    public static Outcome applyDeath(LivingEntity target, Entity attacker, ServerLevel level,
                                     DamageSource source, float amount) {
        return invoke(target, adapter -> adapter.applyDeath(target, attacker, level, source, amount));
    }

    private static Outcome invoke(LivingEntity target, AdapterCall call) {
        if (target == null) return Outcome.NOT_HANDLED;
        List<Map.Entry<String, SovereignDamageAdapter>> ordered = new ArrayList<>(ADAPTERS.entrySet());
        ordered.sort(Map.Entry.comparingByKey());
        for (Map.Entry<String, SovereignDamageAdapter> entry : ordered) {
            SovereignDamageAdapter adapter = entry.getValue();
            final boolean supported;
            try { supported = adapter.supports(target); }
            catch (Throwable supportFailure) { return Outcome.REJECTED; }
            if (!supported) continue;
            try {
                SovereignDamageAdapter.Result result = call.invoke(adapter);
                if (result == SovereignDamageAdapter.Result.APPLIED) return Outcome.APPLIED;
                if (result == SovereignDamageAdapter.Result.REJECTED) return Outcome.REJECTED;
                // A supporting adapter that returns NOT_HANDLED is a contract violation;
                // fail closed rather than silently switching to vanilla damage.
                return Outcome.REJECTED;
            } catch (Throwable adapterFailure) {
                return Outcome.REJECTED;
            }
        }
        return Outcome.NOT_HANDLED;
    }

    public static int registeredCount() { return ADAPTERS.size(); }

    @FunctionalInterface
    private interface AdapterCall {
        SovereignDamageAdapter.Result invoke(SovereignDamageAdapter adapter) throws Exception;
    }
}
