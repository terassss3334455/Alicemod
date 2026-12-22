package net.teramods.alicemod.uecs.persistence;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Versioned, bounded persistence for UECS diagnostics and the Sovereign execution journal.
 * The diagnostic Entries collection remains independent: UECS.replace() can never erase
 * transaction or entity-state records.
 */
public final class UecsJournalSavedData extends SavedData {
    private static final String DATA_ID = "alicemod_uecs_journal";
    private static final int DATA_VERSION = 5;
    private static final int MAX_ENTRIES = 128;
    private static final int MAX_TRANSACTION_ENTRIES = 512;
    private static final int MAX_ENTITY_STATE_ENTRIES = 2048;
    private static final int MAX_ACTIVE_TRANSACTION_ENTRIES = 4096;
    private static final int MAX_WORLD_OPERATION_ENTRIES = 512;
    private static final int MAX_WORLD_OPERATION_HISTORY = 2048;
    private static final int MAX_ACTIVE_WORLD_OPERATIONS = 128;

    private final ArrayList<String> entries = new ArrayList<>();
    private final ArrayList<String> transactions = new ArrayList<>();
    private final ArrayList<String> entityStates = new ArrayList<>();
    private final ArrayList<String> activeTransactions = new ArrayList<>();
    private final ArrayList<String> worldOperations = new ArrayList<>();
    private final ArrayList<String> worldOperationHistory = new ArrayList<>();

    public static UecsJournalSavedData get(MinecraftServer server) {
        if (SovereignActorIngressGate.shouldBlock("uecs-journal", "get")) return null;
        if (server == null) return null;
        ServerLevel overworld = server.overworld();
        if (overworld == null) return null;
        return overworld.getDataStorage().computeIfAbsent(UecsJournalSavedData::load,
                UecsJournalSavedData::new, DATA_ID);
    }

    private static UecsJournalSavedData load(CompoundTag tag) {
        UecsJournalSavedData data = new UecsJournalSavedData();
        copyBounded(tag.getList("Entries", Tag.TAG_STRING), data.entries, MAX_ENTRIES);
        copyBounded(tag.getList("Transactions", Tag.TAG_STRING), data.transactions, MAX_TRANSACTION_ENTRIES);
        copyBounded(tag.getList("EntityStates", Tag.TAG_STRING), data.entityStates, MAX_ENTITY_STATE_ENTRIES);
        copyBounded(tag.getList("ActiveTransactions", Tag.TAG_STRING), data.activeTransactions,
                MAX_ACTIVE_TRANSACTION_ENTRIES);
        copyBounded(tag.getList("WorldOperations", Tag.TAG_STRING), data.worldOperations,
                MAX_WORLD_OPERATION_ENTRIES);
        copyBounded(tag.getList("WorldOperationHistory", Tag.TAG_STRING), data.worldOperationHistory,
                MAX_WORLD_OPERATION_HISTORY);
        // Missing collections are valid v1/v2 saves and are migrated lazily on the next write.
        return data;
    }

    private static void copyBounded(ListTag source, ArrayList<String> target, int maximum) {
        int start = Math.max(0, source.size() - maximum);
        for (int i = start; i < source.size(); i++) target.add(source.getString(i));
    }

    /** Replaces only the legacy UECS diagnostic history. */
    public synchronized void replace(List<String> next) {
        if (SovereignActorIngressGate.shouldBlock("uecs-journal", "replace")) return;
        if (next == null) return;
        ArrayList<String> copy = new ArrayList<>(Math.min(MAX_ENTRIES, next.size()));
        int start = Math.max(0, next.size() - MAX_ENTRIES);
        for (int i = start; i < next.size(); i++) {
            String value = next.get(i);
            if (value != null) copy.add(value.length() > 1024 ? value.substring(0, 1024) : value);
        }
        if (!entries.equals(copy)) {
            entries.clear(); entries.addAll(copy);
            setDirty();
        }
    }

    /** Appends one bounded attack transaction transition. */
    public synchronized void appendTransaction(String value) {
        if (SovereignActorIngressGate.shouldBlock("uecs-journal", "appendTransaction")) return;
        appendBounded(transactions, value, MAX_TRANSACTION_ENTRIES, 1200);
    }


    /**
     * Stores only the latest nonterminal state for each Attack ID. Terminal states remove
     * the ID from this recovery set; the bounded Transactions history remains append-only.
     */
    public synchronized void recordActiveTransaction(UUID attackId, String value, boolean terminal) {
        if (SovereignActorIngressGate.shouldBlock("uecs-journal", "recordActiveTransaction")) return;
        if (attackId == null) return;
        String prefix = attackId + "|";
        activeTransactions.removeIf(existing -> existing.startsWith(prefix));
        if (!terminal && value != null) {
            String safe = value.length() > 1200 ? value.substring(0, 1200) : value;
            activeTransactions.add(safe);
            while (activeTransactions.size() > MAX_ACTIVE_TRANSACTION_ENTRIES) activeTransactions.remove(0);
        }
        setDirty();
    }


    /**
     * Stores the latest stage for one World Bridge Operation ID. Nonterminal operations
     * are retained during compaction; terminal history is evicted before pending work.
     * The record is SavedData-backed and therefore follows the normal world-save lifecycle.
     */
    public synchronized boolean recordWorldOperation(UUID operationId, String value, boolean terminal) {
        if (SovereignActorIngressGate.shouldBlock("uecs-journal", "recordWorldOperation")) return false;
        if (operationId == null || value == null) return false;
        String prefix = operationId + "|";
        int existingIndex = -1;
        for (int i = 0; i < worldOperations.size(); i++) {
            if (worldOperations.get(i).startsWith(prefix)) { existingIndex = i; break; }
        }
        if (existingIndex >= 0) worldOperations.remove(existingIndex);
        if (!terminal && activeWorldOperationCount() >= MAX_ACTIVE_WORLD_OPERATIONS) {
            if (existingIndex >= 0) worldOperations.add(existingIndex, value);
            return false;
        }
        String safe = value.length() > 1400 ? value.substring(0, 1400) : value;
        worldOperations.add(safe);
        while (worldOperations.size() > MAX_WORLD_OPERATION_ENTRIES) {
            int removable = -1;
            for (int i = 0; i < worldOperations.size(); i++) {
                if (isTerminalWorldOperation(worldOperations.get(i))) { removable = i; break; }
            }
            if (removable < 0) {
                // Never evict unresolved submissions to make room for new diagnostics.
                worldOperations.remove(worldOperations.size() - 1);
                if (existingIndex >= 0 && existingIndex < worldOperations.size()) {
                    worldOperations.add(existingIndex, value);
                }
                return false;
            }
            worldOperations.remove(removable);
        }
        worldOperationHistory.add(safe);
        while (worldOperationHistory.size() > MAX_WORLD_OPERATION_HISTORY) worldOperationHistory.remove(0);
        setDirty();
        return true;
    }

    private synchronized int activeWorldOperationCount() {
        int count = 0;
        for (String entry : worldOperations) if (!isTerminalWorldOperation(entry)) count++;
        return count;
    }

    private static boolean isTerminalWorldOperation(String entry) {
        if (entry == null) return true;
        String[] fields = entry.split("\\|", 4);
        if (fields.length < 2) return true;
        return "VERIFIED".equals(fields[1]) || "REJECTED".equals(fields[1])
                || "FAILED".equals(fields[1]) || "ROLLED_BACK".equals(fields[1]);
    }

    public synchronized List<String> worldOperationEntries() {
        return SovereignActorIngressGate.shouldBlock("uecs-journal", "worldOperationEntries") ? List.of() : List.copyOf(worldOperations);
    }
    public synchronized List<String> worldOperationHistoryEntries() {
        return SovereignActorIngressGate.shouldBlock("uecs-journal", "worldOperationHistoryEntries") ? List.of() : List.copyOf(worldOperationHistory);
    }
    public synchronized int activeWorldOperationCountPublic() {
        return SovereignActorIngressGate.shouldBlock("uecs-journal", "activeWorldOperationCount") ? 0 : activeWorldOperationCount();
    }

    /** Replaces the latest state record for one UUID; it does not append unbounded tick history. */
    public synchronized void recordEntityState(UUID entityId, String value) {
        if (entityId == null || value == null) return;
        String prefix = entityId + "|";
        boolean removed = entityStates.removeIf(existing -> existing.startsWith(prefix));
        String safe = value.length() > 1200 ? value.substring(0, 1200) : value;
        entityStates.add(safe);
        while (entityStates.size() > MAX_ENTITY_STATE_ENTRIES) entityStates.remove(0);
        setDirty();
    }

    public synchronized String latestEntityState(UUID entityId) {
        if (SovereignActorIngressGate.shouldBlock("uecs-journal", "latestEntityState")) return null;
        if (entityId == null) return null;
        String prefix = entityId + "|";
        for (int i = entityStates.size() - 1; i >= 0; i--) {
            String value = entityStates.get(i);
            if (value.startsWith(prefix)) return value;
        }
        return null;
    }

    private void appendBounded(ArrayList<String> target, String value, int maximum, int maxLength) {
        if (value == null) return;
        String safe = value.length() > maxLength ? value.substring(0, maxLength) : value;
        target.add(safe);
        while (target.size() > maximum) target.remove(0);
        setDirty();
    }

    public synchronized List<String> entries() {
        return SovereignActorIngressGate.shouldBlock("uecs-journal", "entries") ? List.of() : List.copyOf(entries);
    }
    public synchronized List<String> transactionEntries() {
        return SovereignActorIngressGate.shouldBlock("uecs-journal", "transactionEntries") ? List.of() : List.copyOf(transactions);
    }
    public synchronized List<String> activeTransactionEntries() {
        return SovereignActorIngressGate.shouldBlock("uecs-journal", "activeTransactionEntries") ? List.of() : List.copyOf(activeTransactions);
    }
    public synchronized List<String> entityStateEntries() {
        return SovereignActorIngressGate.shouldBlock("uecs-journal", "entityStateEntries") ? List.of() : List.copyOf(entityStates);
    }

    @Override public synchronized CompoundTag save(CompoundTag tag) {
        if (SovereignActorIngressGate.shouldBlock("uecs-journal", "save")) return new CompoundTag();
        tag.putInt("SchemaVersion", DATA_VERSION);
        putStrings(tag, "Entries", entries);
        putStrings(tag, "Transactions", transactions);
        putStrings(tag, "EntityStates", entityStates);
        putStrings(tag, "ActiveTransactions", activeTransactions);
        putStrings(tag, "WorldOperations", worldOperations);
        putStrings(tag, "WorldOperationHistory", worldOperationHistory);
        return tag;
    }

    private static void putStrings(CompoundTag tag, String key, List<String> values) {
        ListTag list = new ListTag();
        for (String value : values) list.add(StringTag.valueOf(value));
        tag.put(key, list);
    }
}
