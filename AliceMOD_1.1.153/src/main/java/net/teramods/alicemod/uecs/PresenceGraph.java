package net.teramods.alicemod.uecs;

import net.teramods.alicemod.uecs.model.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bounded, observational presence graph. It never owns or mutates Minecraft objects.
 * All public methods are synchronized because some explicit adapters may report from
 * client callbacks while the authoritative graph is updated from the server thread.
 */
public final class PresenceGraph {
    private static final int DEFAULT_MAX_RECORDS = 8192;
    private static final int DEFAULT_MAX_EDGES = 16384;
    private static final int DEFAULT_MAX_HISTORY = 2048;

    private final LinkedHashMap<PresenceKey, PresenceRecord> records = new LinkedHashMap<>();
    private final LinkedHashMap<String, PresenceEdge> edges = new LinkedHashMap<>();
    private final ArrayDeque<PresenceLifecycleEvent> history = new ArrayDeque<>();
    private int maxRecords = DEFAULT_MAX_RECORDS;
    private int maxEdges = DEFAULT_MAX_EDGES;
    private int maxHistory = DEFAULT_MAX_HISTORY;

    public synchronized void configureLimits(int recordLimit, int edgeLimit, int historyLimit) {
        maxRecords = clamp(recordLimit, 256, 65536);
        maxEdges = clamp(edgeLimit, 256, 131072);
        maxHistory = clamp(historyLimit, 128, 16384);
        trim();
    }

    public synchronized PresenceRecord observe(PresenceObservation observation) {
        if (observation == null) return null;
        long now = System.currentTimeMillis();
        PresenceRecord old = records.get(observation.key());
        EnumSet<PresenceState> states = EnumSet.noneOf(PresenceState.class);
        if (old != null) states.addAll(old.states());
        if (old != null && (old.states().contains(PresenceState.REMOVED)
                || old.states().contains(PresenceState.REMOVAL_REQUESTED))
                && observation.states().contains(PresenceState.ACTIVE)) {
            boolean wasConfirmedRemoved = old.states().contains(PresenceState.REMOVED);
            states.remove(PresenceState.REMOVED);
            states.remove(PresenceState.REMOVAL_REQUESTED);
            if (wasConfirmedRemoved) {
                states.add(PresenceState.REGENERATED);
                appendHistory(observation.key(), observation.observedTick(), "REGENERATED",
                        "A previously confirmed removed identity became active again");
            } else {
                // EntityLeaveLevelEvent also represents chunk unload and dimension transfer.
                // Reappearance is observable, but it is not proof of fresh object creation.
                appendHistory(observation.key(), observation.observedTick(), "REAPPEARED",
                        "Identity returned after a level leave; regeneration is not inferred");
            }
        }
        states.addAll(observation.states());
        states.remove(PresenceState.UNKNOWN);
        if (states.isEmpty()) states.add(PresenceState.UNKNOWN);

        long first = old == null ? now : old.firstObservedMillis();
        PresenceRecord updated = new PresenceRecord(observation.key(),
                choose(observation.className(), old == null ? null : old.className()),
                choose(observation.classLoaderName(), old == null ? null : old.classLoaderName()),
                choose(observation.modId(), old == null ? null : old.modId()),
                choose(observation.registryId(), old == null ? null : old.registryId()),
                choose(observation.dimension(), old == null ? null : old.dimension()),
                observation.owner() == null && old != null ? old.owner() : observation.owner(),
                observation.runtimeId() < 0 && old != null ? old.runtimeId() : observation.runtimeId(),
                states,
                mergeAttributes(old == null ? Map.of() : old.attributes(), observation.attributes()),
                first, now, observation.observedTick());
        records.put(observation.key(), updated);

        if (old == null) {
            appendHistory(observation.key(), observation.observedTick(), "DISCOVERED",
                    observation.key().kind().name() + " observed through adapter");
        } else if (!old.states().equals(updated.states()) || !old.dimension().equals(updated.dimension())) {
            appendHistory(observation.key(), observation.observedTick(), "STATE_CHANGED",
                    "states=" + updated.states() + ", dimension=" + updated.dimension());
        }
        trim();
        return updated;
    }

    public synchronized void setState(PresenceKey key, PresenceState state, boolean active,
                                      long serverTick, String detail) {
        PresenceRecord old = records.get(key);
        if (old == null || state == null) return;
        EnumSet<PresenceState> states = EnumSet.noneOf(PresenceState.class);
        states.addAll(old.states());
        boolean changed = active ? states.add(state) : states.remove(state);
        if (!changed) return;
        PresenceRecord updated = new PresenceRecord(old.key(), old.className(), old.classLoaderName(),
                old.modId(), old.registryId(), old.dimension(), old.owner(), old.runtimeId(), states,
                old.attributes(), old.firstObservedMillis(), System.currentTimeMillis(), serverTick);
        records.put(key, updated);
        appendHistory(key, serverTick, active ? "STATE_ADDED" : "STATE_REMOVED",
                state.name() + (detail == null || detail.isBlank() ? "" : ": " + detail));
    }

    public synchronized void markEntityLeft(PresenceKey key, long tick, String detail) {
        PresenceRecord old = records.get(key);
        if (old == null) return;
        EnumSet<PresenceState> states = EnumSet.noneOf(PresenceState.class);
        states.addAll(old.states());
        states.remove(PresenceState.ACTIVE);
        states.remove(PresenceState.REGISTERED);
        states.remove(PresenceState.TICKING);
        states.add(PresenceState.REMOVAL_REQUESTED);
        // EntityLeaveLevelEvent also fires for some unload/transfer paths. It is not
        // proof of permanent world removal, so REMOVED is deliberately not asserted.
        records.put(key, new PresenceRecord(old.key(), old.className(), old.classLoaderName(),
                old.modId(), old.registryId(), old.dimension(), old.owner(), old.runtimeId(), states,
                old.attributes(), old.firstObservedMillis(), System.currentTimeMillis(), tick));
        appendHistory(key, tick, "LEFT_LEVEL",
                detail == null ? "Permanent removal vs unload is not yet reconciled" : detail);
    }

    public synchronized void markConfirmedRemoved(PresenceKey key, long tick, String detail) {
        PresenceRecord old = records.get(key);
        if (old == null) return;
        EnumSet<PresenceState> states = EnumSet.noneOf(PresenceState.class);
        states.addAll(old.states());
        states.remove(PresenceState.ACTIVE);
        states.remove(PresenceState.REGISTERED);
        states.remove(PresenceState.TICKING);
        states.remove(PresenceState.REMOVAL_REQUESTED);
        states.add(PresenceState.REMOVED);
        records.put(key, new PresenceRecord(old.key(), old.className(), old.classLoaderName(),
                old.modId(), old.registryId(), old.dimension(), old.owner(), old.runtimeId(), states,
                old.attributes(), old.firstObservedMillis(), System.currentTimeMillis(), tick));
        appendHistory(key, tick, "CONFIRMED_REMOVED", detail == null ? "Removal was confirmed by its authority" : detail);
    }

    public synchronized void link(PresenceKey from, PresenceKey to, PresenceRelation relation,
                                  long tick, String evidence) {
        if (from == null || to == null || relation == null) return;
        String id = from.externalForm() + "|" + relation.name() + "|" + to.externalForm();
        PresenceEdge previous = edges.get(id);
        edges.put(id, new PresenceEdge(from, to, relation,
                previous == null ? tick : previous.firstObservedTick(), tick));
        if (previous == null) appendHistory(from, tick, "EDGE_ADDED",
                relation.name() + " -> " + to.externalForm() + (evidence == null ? "" : " | " + evidence));
        trim();
    }

    public synchronized PresenceRecord get(PresenceKey key) { return records.get(key); }

    public synchronized List<PresenceRecord> records(int limit) {
        int requested = clamp(limit, 1, 4096);
        ArrayList<PresenceRecord> result = new ArrayList<>(Math.min(requested, records.size()));
        var iterator = records.values().iterator();
        while (iterator.hasNext() && result.size() < requested) result.add(iterator.next());
        return List.copyOf(result);
    }

    public synchronized List<PresenceLifecycleEvent> history(int limit) {
        int requested = clamp(limit, 1, 256);
        ArrayList<PresenceLifecycleEvent> result = new ArrayList<>(Math.min(requested, history.size()));
        var iterator = history.descendingIterator();
        while (iterator.hasNext() && result.size() < requested) result.add(iterator.next());
        return List.copyOf(result);
    }

    public synchronized int count(PresenceKind kind) {
        int count = 0;
        for (PresenceRecord record : records.values()) if (record.key().kind() == kind) count++;
        return count;
    }

    /** Counts records by a stable-ID prefix without exposing or retaining subject references. */
    public synchronized int countStableIdPrefix(PresenceKind kind, String prefix) {
        if (kind == null || prefix == null || prefix.isEmpty()) return 0;
        int count = 0;
        for (PresenceRecord record : records.values()) {
            if (record.key().kind() == kind && record.key().stableId().startsWith(prefix)) count++;
        }
        return count;
    }

    public synchronized int countState(PresenceState state) {
        int count = 0;
        for (PresenceRecord record : records.values()) if (record.states().contains(state)) count++;
        return count;
    }

    public synchronized int size() { return records.size(); }
    public synchronized int edgeCount() { return edges.size(); }
    public synchronized int historySize() { return history.size(); }

    public synchronized void appendExternalHistory(PresenceKey key, long tick, String operation, String detail) {
        appendHistory(key, tick, operation, detail);
    }

    private void appendHistory(PresenceKey key, long tick, String operation, String detail) {
        history.addLast(new PresenceLifecycleEvent(System.currentTimeMillis(), Math.max(0L, tick),
                key, operation, detail == null ? "" : detail));
        while (history.size() > maxHistory) history.removeFirst();
    }

    private void trim() {
        while (records.size() > maxRecords) {
            PresenceKey removable = null;
            // Evict confirmed removals first, then inactive observations. Keep ACTIVE and
            // PERSISTED records for as long as possible; only fall back when every node is live.
            for (Map.Entry<PresenceKey, PresenceRecord> entry : records.entrySet()) {
                if (entry.getValue().states().contains(PresenceState.REMOVED)) {
                    removable = entry.getKey();
                    break;
                }
            }
            if (removable == null) {
                for (Map.Entry<PresenceKey, PresenceRecord> entry : records.entrySet()) {
                    Set<PresenceState> states = entry.getValue().states();
                    if (!states.contains(PresenceState.ACTIVE) && !states.contains(PresenceState.PERSISTED)) {
                        removable = entry.getKey();
                        break;
                    }
                }
            }
            if (removable == null) removable = records.keySet().iterator().next();
            PresenceKey evicted = removable;
            PresenceRecord record = records.remove(evicted);
            edges.entrySet().removeIf(entry -> entry.getValue().from().equals(evicted)
                    || entry.getValue().to().equals(evicted));
            appendHistory(evicted, record == null ? 0L : record.lastObservedTick(), "EVICTED",
                    "Presence graph capacity reached; oldest eligible record was evicted");
        }
        while (edges.size() > maxEdges) edges.remove(edges.keySet().iterator().next());
    }

    private static Map<String, String> mergeAttributes(Map<String, String> old, Map<String, String> next) {
        if (next == null || next.isEmpty()) return old;
        LinkedHashMap<String, String> merged = new LinkedHashMap<>(old);
        for (Map.Entry<String, String> entry : next.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null)
                merged.put(entry.getKey(), entry.getValue().length() > 256
                        ? entry.getValue().substring(0, 256) : entry.getValue());
        }
        if (merged.size() > 32) {
            var iterator = merged.keySet().iterator();
            while (merged.size() > 32 && iterator.hasNext()) { iterator.next(); iterator.remove(); }
        }
        return Map.copyOf(merged);
    }

    private static String choose(String preferred, String fallback) {
        return preferred == null || preferred.isBlank() || preferred.equals("unknown") ?
                (fallback == null ? "unknown" : fallback) : preferred;
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
