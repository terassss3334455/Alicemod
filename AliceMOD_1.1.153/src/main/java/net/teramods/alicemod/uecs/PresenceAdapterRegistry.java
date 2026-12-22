package net.teramods.alicemod.uecs;

import net.teramods.alicemod.uecs.model.PresenceObservation;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class PresenceAdapterRegistry {
    private final CopyOnWriteArrayList<PresenceAdapter<?>> adapters = new CopyOnWriteArrayList<>();

    public void register(PresenceAdapter<?> adapter) {
        if (adapter == null) return;
        for (PresenceAdapter<?> existing : adapters) {
            if (existing.getClass() == adapter.getClass()) return;
        }
        adapters.add(adapter);
    }

    public boolean observe(Object subject, long serverTick, PresenceGraph graph) {
        if (subject == null || graph == null) return false;
        for (PresenceAdapter<?> adapter : adapters) {
            try {
                if (!adapter.supports(subject)) continue;
                PresenceObservation observation = castObserve(adapter, subject, serverTick);
                if (observation != null) graph.observe(observation);
                return observation != null;
            } catch (RuntimeException | LinkageError ignored) {
                // An optional adapter failure is isolated; other adapters and native MOD systems continue.
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static PresenceObservation castObserve(PresenceAdapter<?> adapter, Object subject, long tick) {
        return ((PresenceAdapter<Object>) adapter).observe(subject, tick);
    }

    public List<PresenceAdapter<?>> adapters() { return List.copyOf(adapters); }

    public List<String> statusLines() {
        return adapters.stream().map(adapter -> adapter.kind().name() + "=" + adapter.getClass().getSimpleName()).toList();
    }
}
