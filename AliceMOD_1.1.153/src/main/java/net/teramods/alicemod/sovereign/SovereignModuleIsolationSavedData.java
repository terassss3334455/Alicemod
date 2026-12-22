package net.teramods.alicemod.sovereign;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashMap;
import java.util.Map;

/** Persistent, explicitly selected module/JAR tombstones for the Digital Severance Blade. */
public final class SovereignModuleIsolationSavedData extends SavedData {
    private static final String DATA_NAME = "alicemod_sovereign_module_tombstones_v1";
    private final Map<String, ModuleLock> modules = new LinkedHashMap<>();

    public record ModuleLock(String sourceJar, String namespace, String selectedClass) { }

    private SovereignModuleIsolationSavedData() { }

    private boolean alicemod$blockedForeignLedgerWrite(String operation) {
        return NamelessAegisForeignJarGate.shouldBlockManagedActorMutation(
                this, "sovereign-module-tombstone-ledger", "alicemod", operation);
    }

    public static SovereignModuleIsolationSavedData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                SovereignModuleIsolationSavedData::load,
                SovereignModuleIsolationSavedData::new, DATA_NAME);
    }

    private static SovereignModuleIsolationSavedData load(CompoundTag tag) {
        SovereignModuleIsolationSavedData data = new SovereignModuleIsolationSavedData();
        ListTag list = tag.getList("Modules", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            String jar = safe(entry.getString("SourceJar"));
            if (jar.isBlank()) continue;
            data.modules.put(jar, new ModuleLock(jar,
                    safe(entry.getString("Namespace")), safe(entry.getString("SelectedClass"))));
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (ModuleLock lock : modules.values()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("SourceJar", safe(lock.sourceJar()));
            entry.putString("Namespace", safe(lock.namespace()));
            entry.putString("SelectedClass", safe(lock.selectedClass()));
            list.add(entry);
        }
        tag.put("Modules", list);
        return tag;
    }

    public boolean seal(String sourceJar, String namespace, String selectedClass) {
        if (alicemod$blockedForeignLedgerWrite("SovereignModuleIsolationSavedData.seal")) return false;
        String jar = safe(sourceJar);
        if (jar.isBlank()) return false;
        if (modules.containsKey(jar)) return false;
        modules.put(jar, new ModuleLock(jar, safe(namespace), safe(selectedClass)));
        setDirty();
        return true;
    }

    public boolean isSealed(String sourceJar) {
        String jar = safe(sourceJar);
        return !jar.isBlank() && modules.containsKey(jar);
    }

    /** Namespace fallback is scoped to a module that was explicitly selected by its JAR. */
    public boolean isNamespaceSealed(String namespace) {
        String value = safe(namespace);
        if (value.isBlank()) return false;
        for (ModuleLock lock : modules.values()) if (value.equals(lock.namespace())) return true;
        return false;
    }

    public java.util.List<ModuleLock> snapshot() { return java.util.List.copyOf(modules.values()); }

    private static String safe(String value) { return value == null ? "" : value; }
}
