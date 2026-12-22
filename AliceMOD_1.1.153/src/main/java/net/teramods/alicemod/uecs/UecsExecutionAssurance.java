package net.teramods.alicemod.uecs;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Bounded, idempotent execution ledger. This class observes execution phases only;
 * it never retries, duplicates, authorizes, or changes the underlying gameplay action.
 */
public final class UecsExecutionAssurance {
    public enum Stage { REQUESTED, STARTED, COMPLETED, APPLIED, VERIFIED, FAILED }
    private static final int MAX_RECORDS = 512;
    private static final ConcurrentHashMap<UUID, Entry> ENTRIES = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedDeque<UUID> ORDER = new ConcurrentLinkedDeque<>();
    private static final ConcurrentHashMap<UUID, UUID> PENDING_BY_TARGET = new ConcurrentHashMap<>();

    private UecsExecutionAssurance() { }

    public static UUID request(String type, String owner, String target, long tick, String evidence) {
        UUID id = UUID.randomUUID();
        Entry entry = new Entry(id, clean(type), clean(owner), clean(target), Stage.REQUESTED,
                tick, tick, clean(evidence));
        ENTRIES.put(id, entry);
        ORDER.addLast(id);
        trim();
        return id;
    }

    /** Advances exactly one phase. Repeated or out-of-order callbacks are ignored. */
    public static boolean advance(UUID id, Stage next, long tick, String evidence) {
        if (id == null || next == null || next == Stage.REQUESTED) return false;
        final boolean[] changed = {false};
        ENTRIES.computeIfPresent(id, (key, old) -> {
            if (old.stage == Stage.FAILED || old.stage == Stage.VERIFIED) return old;
            if (next == Stage.FAILED) {
                changed[0] = true;
                return new Entry(old.id, old.type, old.owner, old.target, Stage.FAILED,
                        old.requestTick, tick, join(old.evidence, evidence));
            }
            if (next.ordinal() != old.stage.ordinal() + 1) return old;
            changed[0] = true;
            return new Entry(old.id, old.type, old.owner, old.target, next,
                    old.requestTick, tick, join(old.evidence, evidence));
        });
        return changed[0];
    }

    public static void bindTarget(UUID operationId, UUID targetId) {
        if (operationId != null && targetId != null && ENTRIES.containsKey(operationId))
            PENDING_BY_TARGET.put(targetId, operationId);
    }

    /** Completes the operation associated with an exact server-side target result. */
    public static boolean completeTarget(UUID targetId, boolean effectApplied, boolean verified,
                                         long tick, String evidence) {
        if (targetId == null) return false;
        UUID id = PENDING_BY_TARGET.remove(targetId);
        if (id == null) return false;
        if (!effectApplied) return advance(id, Stage.FAILED, tick, evidence);
        Entry entry = ENTRIES.get(id);
        if (entry == null) return false;
        if (entry.stage == Stage.COMPLETED) advance(id, Stage.APPLIED, tick, evidence);
        if (verified) advance(id, Stage.VERIFIED, tick, "server result verified: " + clean(evidence));
        return true;
    }

    public static int expirePending(long tick, long timeoutTicks) {
        int expired = 0;
        for (Map.Entry<UUID, UUID> pending : PENDING_BY_TARGET.entrySet()) {
            Entry entry = ENTRIES.get(pending.getValue());
            if (entry != null && tick - entry.updateTick >= Math.max(1L, timeoutTicks)
                    && PENDING_BY_TARGET.remove(pending.getKey(), pending.getValue())) {
                advance(entry.id, Stage.FAILED, tick, "no terminal target result observed before timeout");
                expired++;
            }
        }
        return expired;
    }

    public static List<String> lines(int requestedLimit) {
        int limit = Math.max(1, Math.min(100, requestedLimit));
        ArrayList<String> result = new ArrayList<>(limit);
        var iterator = ORDER.descendingIterator();
        while (iterator.hasNext() && result.size() < limit) {
            Entry e = ENTRIES.get(iterator.next());
            if (e == null) continue;
            result.add(e.stage + " id=" + e.id + " type=" + e.type + " owner=" + e.owner
                    + " target=" + e.target + " requestedTick=" + e.requestTick
                    + " updatedTick=" + e.updateTick + " evidence=" + e.evidence);
        }
        return List.copyOf(result);
    }

    public static int pendingCount() { return PENDING_BY_TARGET.size(); }
    public static int size() { return ENTRIES.size(); }

    private static void trim() {
        while (ENTRIES.size() > MAX_RECORDS) {
            UUID oldest = ORDER.pollFirst();
            if (oldest == null) break;
            ENTRIES.remove(oldest);
            PENDING_BY_TARGET.entrySet().removeIf(e -> e.getValue().equals(oldest));
        }
    }

    private static String clean(String value) {
        if (value == null || value.isBlank()) return "unknown";
        String text = value.replace('\n', ' ').replace('\r', ' ');
        return text.length() > 240 ? text.substring(0, 240) : text;
    }
    private static String join(String a, String b) {
        String merged = a + " -> " + clean(b);
        return merged.length() > 900 ? merged.substring(merged.length() - 900) : merged;
    }

    private record Entry(UUID id, String type, String owner, String target, Stage stage,
                         long requestTick, long updateTick, String evidence) { }
}
