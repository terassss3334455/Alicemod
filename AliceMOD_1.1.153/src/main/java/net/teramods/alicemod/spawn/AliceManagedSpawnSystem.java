package net.teramods.alicemod.spawn;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.UUID;

/**
 * Central ingress for newly-created mobs.
 *
 * The original Mob instance is deliberately adopted instead of being replaced. Keeping the
 * original concrete class and EntityType is the only generic way to retain arbitrary third-party
 * renderer bindings, AI goals, synced data and animation controllers without per-mod adapters.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class AliceManagedSpawnSystem {
    private static final String ROOT = "AliceManagedSpawn";
    private static final String MANAGED = "Managed";
    private static final String ORIGINAL_TYPE = "OriginalEntityType";
    private static final String IMPLEMENTATION = "ImplementationClass";
    private static final String ORIGIN = "Origin";
    private static final String SPAWN_EGG_ITEM = "SpawnEggItem";
    private static final String DIMENSION = "Dimension";
    private static final String FIRST_SEEN_TICK = "FirstSeenTick";
    private static final String FIRST_SEEN_UUID = "FirstSeenUUID";
    private static final String FIRST_X = "FirstX";
    private static final String FIRST_Y = "FirstY";
    private static final String FIRST_Z = "FirstZ";

    private static final Map<Mob, PendingSpawn> PENDING = new WeakHashMap<>();

    private AliceManagedSpawnSystem() {}

    /** Captures the authoritative Forge spawn reason before vanilla/mod initialization completes. */
    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void captureFinalizeSpawn(MobSpawnEvent.FinalizeSpawn event) {
        if (event == null || !AliceConfig.MANAGED_SPAWN_SYSTEM_ENABLED.get()) return;
        Mob mob = event.getEntity();
        if (mob == null || mob.level().isClientSide) return;
        try {
            // AliceMOD-created entities are deliberately outside this ingress manager.
            // This includes AliceMOD EntityTypes/classes and vanilla/foreign mobs created
            // from an AliceMOD-owned spawn call (for example, a helper that spawns a vanilla mob).
            if (isAliceModOwnedTypeOrClass(mob) || isAliceModSpawnCallOnStack()) return;

            MobSpawnType type = event.getSpawnType();
            String origin = type == null ? "FINALIZE_UNKNOWN" : type.name();
            String eggItem = isSpawnEggOrigin(origin) ? resolveSpawnEggItemId(mob.getType()) : "";
            synchronized (PENDING) {
                PENDING.put(mob, new PendingSpawn(origin, eggItem));
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.debug("Managed spawn source capture failed for {}: {}",
                    safeTypeId(mob.getType()), failure.toString());
        }
    }

    /**
     * Final common ingress for entity additions. It catches direct addFreshEntity calls from
     * vanilla, Forge, spawn eggs, commands, world generation and other mods.
     * No entity is cancelled, recreated, or moved by this observer.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void adoptEntityAtWorldIngress(EntityJoinLevelEvent event) {
        // This config gate belongs only to the optional managed-spawn metadata feature.
        // It never cancels or replaces the original Forge/Minecraft spawn operation.
        if (!AliceConfig.MANAGED_SPAWN_SYSTEM_ENABLED.get()
                || event == null || event.isCanceled() || event.getLevel().isClientSide) return;
        Entity joined = event.getEntity();
        if (!(joined instanceof Mob mob)) return;

        try {
            // Never adopt AliceMOD's own entities. For disk loads, only the entity's
            // registered type/class is used: a chunk load initiated by AliceMOD must not
            // accidentally exempt unrelated saved mobs in that chunk.
            boolean aliceOwned = isAliceModOwnedTypeOrClass(mob)
                    || (!event.loadedFromDisk() && isAliceModSpawnCallOnStack());
            if (aliceOwned) {
                synchronized (PENDING) { PENDING.remove(mob); }
                return;
            }

            CompoundTag data = mob.getPersistentData().getCompound(ROOT);
            if (data.getBoolean(MANAGED)) return;

            PendingSpawn pending;
            synchronized (PENDING) {
                pending = PENDING.remove(mob);
            }

            String origin;
            String eggItem = "";
            if (pending != null) {
                origin = pending.origin;
                eggItem = pending.spawnEggItemId;
            } else {
                MobSpawnType spawnType = mob.getSpawnType();
                if (isVanillaSummonCommandOnStack()) {
                    origin = "SUMMON_COMMAND";
                } else if (spawnType != null) {
                    origin = spawnType.name();
                } else {
                    origin = event.loadedFromDisk() ? "PERSISTED_LOAD" : "DIRECT_OR_MOD_API";
                }
                if (isSpawnEggOrigin(origin)) eggItem = resolveSpawnEggItemId(mob.getType());
            }

            writeManagedIdentity(mob, data, origin, eggItem);
            mob.getPersistentData().put(ROOT, data);
        } catch (Throwable failure) {
            // Spawn capture must never prevent a legitimate mob from joining the world.
            AliceMOD.LOGGER.debug("Managed spawn adoption failed for {} ({}): {}",
                    safeTypeId(mob.getType()), mob.getUUID(), failure.toString());
        }
    }

    /**
     * True for EntityTypes registered by AliceMOD or concrete classes implemented in
     * AliceMOD's own Java package. This also works when such entities are loaded from disk.
     */
    private static boolean isAliceModOwnedTypeOrClass(Entity entity) {
        if (entity == null) return false;
        try {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (key != null) {
                String id = key.toString();
                int separator = id.indexOf(':');
                if (separator > 0 && AliceMOD.MODID.equals(id.substring(0, separator))) return true;
            }
        } catch (Throwable ignored) {
            // The concrete class check below remains available if registry lookup is unavailable.
        }
        try {
            String implementation = entity.getClass().getName();
            return implementation.startsWith("net.teramods.alicemod.");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Detects mobs spawned by AliceMOD code even when AliceMOD deliberately creates a
     * vanilla or another mod's EntityType. The event handler's own frame is excluded.
     */
    private static boolean isAliceModSpawnCallOnStack() {
        final String ownPackage = "net.teramods.alicemod.";
        final String managerClass = AliceManagedSpawnSystem.class.getName();
        try {
            return StackWalker.getInstance().walk(frames -> frames.anyMatch(frame -> {
                String caller = frame.getClassName();
                return caller.startsWith(ownPackage)
                        && !caller.equals(managerClass)
                        && !caller.startsWith(managerClass + "$" );
            }));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void writeManagedIdentity(Mob mob, CompoundTag data, String origin, String eggItem) {
        data.putBoolean(MANAGED, true);
        data.putString(ORIGINAL_TYPE, safeTypeId(mob.getType()));
        data.putString(IMPLEMENTATION, mob.getClass().getName());
        data.putString(ORIGIN, origin == null || origin.isBlank() ? "UNKNOWN" : origin);
        data.putString(SPAWN_EGG_ITEM, eggItem == null ? "" : eggItem);
        data.putString(DIMENSION, mob.level().dimension().location().toString());
        data.putLong(FIRST_SEEN_TICK, mob.level().getGameTime());
        data.putString(FIRST_SEEN_UUID, mob.getUUID().toString());
        data.putDouble(FIRST_X, mob.getX());
        data.putDouble(FIRST_Y, mob.getY());
        data.putDouble(FIRST_Z, mob.getZ());
    }

    private static boolean isSpawnEggOrigin(String origin) {
        return "SPAWN_EGG".equals(origin) || "DISPENSER".equals(origin);
    }

    @SuppressWarnings("removal")
    private static String resolveSpawnEggItemId(EntityType<?> type) {
        try {
            SpawnEggItem egg = ForgeSpawnEggItem.fromEntityType(type);
            if (egg == null) egg = SpawnEggItem.byId(type);
            if (egg == null) return "";
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(egg);
            return key == null ? "" : key.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isVanillaSummonCommandOnStack() {
        try {
            return StackWalker.getInstance().walk(frames -> frames.anyMatch(frame ->
                    "net.minecraft.server.commands.SummonCommand".equals(frame.getClassName())));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String safeTypeId(EntityType<?> type) {
        try {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            return key == null ? "unknown" : key.toString();
        } catch (Throwable ignored) {
            return "unknown";
        }
    }

    /** Returns true when this mob has been adopted by the AliceMOD spawn manager. */
    public static boolean isManaged(Entity entity) {
        if (!(entity instanceof Mob mob)) return false;
        try { return mob.getPersistentData().getCompound(ROOT).getBoolean(MANAGED); }
        catch (Throwable ignored) { return false; }
    }

    /** Returns the captured origin, e.g. SPAWN_EGG, NATURAL, SPAWNER, SUMMON_COMMAND or PERSISTED_LOAD. */
    public static String getOrigin(Entity entity) {
        if (!(entity instanceof Mob mob)) return "NOT_A_MOB";
        try {
            CompoundTag data = mob.getPersistentData().getCompound(ROOT);
            return data.getBoolean(MANAGED) ? data.getString(ORIGIN) : "UNMANAGED";
        } catch (Throwable ignored) {
            return "UNKNOWN";
        }
    }

    /** Returns the spawn-egg registry ID when the captured origin is a spawn egg, otherwise empty. */
    public static String getSpawnEggItemId(Entity entity) {
        if (!(entity instanceof Mob mob)) return "";
        try { return mob.getPersistentData().getCompound(ROOT).getString(SPAWN_EGG_ITEM); }
        catch (Throwable ignored) { return ""; }
    }

    /** Returns the original EntityType ID captured at first adoption. */
    public static String getOriginalEntityTypeId(Entity entity) {
        if (!(entity instanceof Mob mob)) return "";
        try { return mob.getPersistentData().getCompound(ROOT).getString(ORIGINAL_TYPE); }
        catch (Throwable ignored) { return ""; }
    }

    /** Returns the concrete implementation class whose renderer, AI and animation data are retained. */
    public static String getOriginalImplementationClass(Entity entity) {
        if (!(entity instanceof Mob mob)) return "";
        try { return mob.getPersistentData().getCompound(ROOT).getString(IMPLEMENTATION); }
        catch (Throwable ignored) { return ""; }
    }


    /** Returns a read-only snapshot of the spawn identity stored on this mob. */
    public static SpawnRecord getRecord(Entity entity) {
        if (!(entity instanceof Mob mob)) return null;
        try {
            CompoundTag data = mob.getPersistentData().getCompound(ROOT);
            if (!data.getBoolean(MANAGED)) return null;
            return new SpawnRecord(
                    data.getString(FIRST_SEEN_UUID),
                    data.getString(ORIGINAL_TYPE),
                    data.getString(IMPLEMENTATION),
                    data.getString(ORIGIN),
                    data.getString(SPAWN_EGG_ITEM),
                    data.getString(DIMENSION),
                    data.getLong(FIRST_SEEN_TICK),
                    data.getDouble(FIRST_X),
                    data.getDouble(FIRST_Y),
                    data.getDouble(FIRST_Z));
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Immutable metadata snapshot; it never exposes the entity's mutable PersistentData. */
    public static final class SpawnRecord {
        private final String entityUuid;
        private final String originalEntityTypeId;
        private final String implementationClass;
        private final String origin;
        private final String spawnEggItemId;
        private final String dimension;
        private final long firstSeenTick;
        private final double x;
        private final double y;
        private final double z;

        private SpawnRecord(String entityUuid, String originalEntityTypeId, String implementationClass,
                            String origin, String spawnEggItemId, String dimension,
                            long firstSeenTick, double x, double y, double z) {
            this.entityUuid = entityUuid;
            this.originalEntityTypeId = originalEntityTypeId;
            this.implementationClass = implementationClass;
            this.origin = origin;
            this.spawnEggItemId = spawnEggItemId;
            this.dimension = dimension;
            this.firstSeenTick = firstSeenTick;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public String entityUuid() { return entityUuid; }
        public String originalEntityTypeId() { return originalEntityTypeId; }
        public String implementationClass() { return implementationClass; }
        public String origin() { return origin; }
        public String spawnEggItemId() { return spawnEggItemId; }
        public String dimension() { return dimension; }
        public long firstSeenTick() { return firstSeenTick; }
        public double x() { return x; }
        public double y() { return y; }
        public double z() { return z; }
    }

    private static final class PendingSpawn {
        private final String origin;
        private final String spawnEggItemId;

        private PendingSpawn(String origin, String spawnEggItemId) {
            this.origin = origin;
            this.spawnEggItemId = spawnEggItemId;
        }
    }
}
