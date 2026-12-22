package net.teramods.alicemod.sovereign;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;

/**
 * Explicit, additive registry for compatibility adapters that use another mod's
 * documented/public lifecycle API. This class never reflects into private members,
 * writes foreign registries, or touches JVM instrumentation.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignErasureAdapterRegistry {
    private static final Map<String, SovereignErasureAdapter> ADAPTERS = new ConcurrentHashMap<>();
    private static final Map<UUID, RequestState> REQUESTED = new ConcurrentHashMap<>();
    private static final long REQUEST_STATE_TTL_TICKS = 1200L;

    private SovereignErasureAdapterRegistry() { }

    public static int registeredCount() { return ADAPTERS.size(); }

    private static final class RequestState {
        private final WeakReference<Entity> target;
        private final int entityId;
        private final String dimension;
        private final Set<String> adapterIds = new ConcurrentSkipListSet<>();
        private volatile long touchedAt;

        private RequestState(Entity target, ServerLevel level) {
            this.target = new WeakReference<>(target);
            this.entityId = target.getId();
            this.dimension = level.dimension().location().toString();
            this.touchedAt = level.getGameTime();
        }

        private boolean matches(Entity candidate, ServerLevel level) {
            return candidate != null && level != null && target.get() == candidate
                    && entityId == candidate.getId()
                    && dimension.equals(level.dimension().location().toString());
        }
    }

    /** Register an adapter during the registering mod's normal setup lifecycle. */
    public static void register(String ownerModId, SovereignErasureAdapter adapter) {
        if (ownerModId == null || !ownerModId.matches("[a-z0-9_.-]{1,64}"))
            throw new IllegalArgumentException("Invalid adapter owner mod id");
        if (adapter == null || adapter.id() == null
                || !adapter.id().matches("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,96}"))
            throw new IllegalArgumentException("Adapter id must be namespaced");
        if (!adapter.id().startsWith(ownerModId + ":"))
            throw new IllegalArgumentException("Adapter id namespace must match owner mod id");
        SovereignErasureAdapter previous = ADAPTERS.putIfAbsent(adapter.id(), adapter);
        if (previous != null && previous != adapter)
            throw new IllegalStateException("Duplicate AliceMOD erasure adapter: " + adapter.id());
        AliceMOD.LOGGER.info("[SOVEREIGN_ERASURE_ADAPTER] registered id={} owner={}", adapter.id(), ownerModId);
    }

    /**
     * Requests a documented owner-side action. A REQUESTED result is never considered
     * terminal success; the caller must verify the exact target's absence from both indexes.
     * Foreign targets do not receive a generic reflective removal fallback.
     */
    enum Outcome { NOT_HANDLED, REQUESTED, REJECTED }

    static Outcome request(Entity target, ServerLevel level, DamageSource source, SovereignErasureContext context) {
        if (target == null || level == null || source == null || context == null) return Outcome.REJECTED;
        expireStale(level, target.getUUID());
        RequestState state = REQUESTED.compute(target.getUUID(), (uuid, current) ->
                current != null && current.matches(target, level) ? current : new RequestState(target, level));
        state.touchedAt = level.getGameTime();

        List<SovereignErasureAdapter> ordered = new ArrayList<>(ADAPTERS.values());
        ordered.sort(Comparator.comparing(SovereignErasureAdapterRegistry::safeId));
        for (SovereignErasureAdapter adapter : ordered) {
            final boolean supported;
            try { supported = adapter.supports(target); }
            catch (Throwable supportFailure) {
                REQUESTED.remove(target.getUUID(), state);
                AliceMOD.LOGGER.warn("[SOVEREIGN_ERASURE_ADAPTER] support check failed closed id={} type={} reason={}",
                        safeId(adapter), target.getType(), supportFailure.toString());
                return Outcome.REJECTED;
            }
            if (!supported) continue;
            try {
                SovereignErasureAdapter.Result result = adapter.request(target, level, source, context);
                if (result == SovereignErasureAdapter.Result.REQUESTED) {
                    state.adapterIds.add(adapter.id());
                    state.touchedAt = level.getGameTime();
                    AliceMOD.LOGGER.info("[SOVEREIGN_ERASURE_ADAPTER] request accepted id={} type={} uuid={}",
                            adapter.id(), target.getType(), target.getUUID());
                    return Outcome.REQUESTED;
                }
                REQUESTED.remove(target.getUUID(), state);
                return Outcome.REJECTED;
            } catch (Throwable failure) {
                REQUESTED.remove(target.getUUID(), state);
                AliceMOD.LOGGER.warn("[SOVEREIGN_ERASURE_ADAPTER] adapter failed closed id={} type={} reason={}",
                        safeId(adapter), target.getType(), failure.toString());
                return Outcome.REJECTED;
            }
        }
        if (state.adapterIds.isEmpty()) REQUESTED.remove(target.getUUID(), state);
        return Outcome.NOT_HANDLED;
    }

    /** Notify only adapters that accepted a request for this exact entity instance. */
    static void confirmed(Entity target, ServerLevel level, SovereignErasureContext context) {
        if (target == null || level == null || context == null) return;
        RequestState state = REQUESTED.get(target.getUUID());
        if (state == null || !state.matches(target, level) || !REQUESTED.remove(target.getUUID(), state)) return;
        for (String id : state.adapterIds) {
            SovereignErasureAdapter adapter = ADAPTERS.get(id);
            if (adapter == null) continue;
            try { adapter.onConfirmed(target, context); }
            catch (Throwable failure) {
                AliceMOD.LOGGER.warn("[SOVEREIGN_ERASURE_ADAPTER] confirmation callback failed id={} reason={}",
                        safeId(adapter), failure.toString());
            }
        }
    }

    /** Drop tracking when a request is cancelled, abandoned, or exhausts retries. */
    static void abandon(Entity target) {
        if (target == null) return;
        RequestState state = REQUESTED.get(target.getUUID());
        if (state != null && state.target.get() == target) REQUESTED.remove(target.getUUID(), state);
    }

    static void abandon(UUID targetId) {
        if (targetId != null) REQUESTED.remove(targetId);
    }

    private static void expireStale(ServerLevel level, UUID except) {
        long now = level.getGameTime();
        for (Map.Entry<UUID, RequestState> entry : REQUESTED.entrySet()) {
            if (entry.getKey().equals(except)) continue;
            RequestState state = entry.getValue();
            if (state.target.get() == null || now >= state.touchedAt
                    && now - state.touchedAt > REQUEST_STATE_TTL_TICKS) {
                REQUESTED.remove(entry.getKey(), state);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        REQUESTED.clear();
    }

    private static String safeId(SovereignErasureAdapter adapter) {
        try { return adapter.id(); } catch (Throwable ignored) { return "~unknown"; }
    }
}
