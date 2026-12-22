package net.teramods.alicemod.sovereign;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Explicit registration point for non-Entity target adapters. No heap scan or classpath guessing. */
public final class SovereignManagedTargetRegistry {
    private static final CopyOnWriteArrayList<SovereignManagedTargetAdapter> ADAPTERS = new CopyOnWriteArrayList<>();
    private SovereignManagedTargetRegistry() { }

    public static void register(SovereignManagedTargetAdapter adapter) {
        if (adapter == null || adapter.adapterId() == null || adapter.adapterId().isBlank())
            throw new IllegalArgumentException("adapter and non-empty adapterId are required");
        ADAPTERS.removeIf(existing -> existing.adapterId().equals(adapter.adapterId()));
        ADAPTERS.add(adapter);
    }

    public static void unregister(String adapterId) {
        if (adapterId == null) return;
        ADAPTERS.removeIf(adapter -> adapter.adapterId().equals(adapterId));
    }

    public static List<SovereignManagedTargetAdapter> snapshot() { return List.copyOf(ADAPTERS); }
}
