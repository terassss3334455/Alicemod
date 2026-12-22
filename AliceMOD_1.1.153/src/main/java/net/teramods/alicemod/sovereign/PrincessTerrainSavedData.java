package net.teramods.alicemod.sovereign;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Persistent, dimension-local restoration journal and player-build exclusion index. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class PrincessTerrainSavedData extends SavedData {
    private static final String DATA_NAME = "alicemod_nameless_princess_terrain";
    private static final int MAX_TRACKED_PLAYER_POSITIONS = 65_536;
    private static final int MAX_PENDING_RESTORES = 32768;
    private final Map<Long, Entry> entries = new HashMap<>();
    private final Map<UUID, Integer> ownerCounts = new HashMap<>();
    private final Set<Long> playerPlaced = new HashSet<>();
    private boolean playerTrackingOverflow;

    private record Entry(BlockPos pos, BlockState state, UUID owner, boolean restoreWhenLoaded, BlockState replacement) {}

    public static PrincessTerrainSavedData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(PrincessTerrainSavedData::load,
                PrincessTerrainSavedData::new, DATA_NAME);
    }

    private PrincessTerrainSavedData() {}

    private static PrincessTerrainSavedData load(CompoundTag tag) {
        PrincessTerrainSavedData data = new PrincessTerrainSavedData();
        data.playerTrackingOverflow = tag.getBoolean("PlayerTrackingOverflow");
        ListTag placed = tag.getList("PlayerPlaced", Tag.TAG_LONG);
        for (int i = 0; i < placed.size() && i < MAX_TRACKED_PLAYER_POSITIONS; i++) data.playerPlaced.add(((net.minecraft.nbt.LongTag) placed.get(i)).getAsLong());
        ListTag saved = tag.getList("Entries", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(saved.size(), MAX_PENDING_RESTORES); i++) {
            CompoundTag item = saved.getCompound(i);
            UUID owner = item.hasUUID("Owner") ? item.getUUID("Owner") : new UUID(0L, 0L);
            BlockPos pos = BlockPos.of(item.getLong("Pos"));
            BlockState original = readState(item);
            BlockState replacement = item.contains("Replacement", Tag.TAG_COMPOUND)
                    ? readState(item.getCompound("Replacement")) : AliceMOD.PRINCESS_MATTER.get().defaultBlockState();
            Entry entry = new Entry(pos, original, owner, item.getBoolean("Restore"), replacement);
            if (data.entries.putIfAbsent(pos.asLong(), entry) == null) data.ownerCounts.merge(owner, 1, Integer::sum);
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag) {
        tag.putBoolean("PlayerTrackingOverflow", playerTrackingOverflow);
        ListTag placed = new ListTag();
        for (Long pos : playerPlaced) { net.minecraft.nbt.LongTag value = net.minecraft.nbt.LongTag.valueOf(pos); placed.add(value); }
        tag.put("PlayerPlaced", placed);
        ListTag saved = new ListTag();
        for (Entry entry : entries.values()) {
            CompoundTag item = new CompoundTag();
            item.putLong("Pos", entry.pos().asLong());
            item.putUUID("Owner", entry.owner());
            item.putBoolean("Restore", entry.restoreWhenLoaded());
            writeState(item, entry.state());
            CompoundTag replacement = new CompoundTag();
            writeState(replacement, entry.replacement());
            item.put("Replacement", replacement);
            saved.add(item);
        }
        tag.put("Entries", saved);
        return tag;
    }

    public void markPlayerPlaced(BlockPos pos) {
        if (pos == null || playerTrackingOverflow) return;
        if (playerPlaced.size() >= MAX_TRACKED_PLAYER_POSITIONS) {
            playerTrackingOverflow = true;
            playerPlaced.clear();
            setDirty();
        } else if (playerPlaced.add(pos.asLong())) setDirty();
    }

    public void markPlayerBroken(BlockPos pos) {
        if (pos != null && playerPlaced.remove(pos.asLong())) setDirty();
    }

    public boolean isPlayerPlaced(BlockPos pos) {
        return playerTrackingOverflow || pos == null || playerPlaced.contains(pos.asLong());
    }

    private boolean hasJournalEntry(BlockPos pos) {
        return pos != null && entries.containsKey(pos.asLong());
    }

    public int ownerEntryCount(UUID owner) {
        return owner == null ? 0 : ownerCounts.getOrDefault(owner, 0);
    }

    public boolean record(BlockPos pos, BlockState original, UUID owner) {
        if (pos == null || original == null || owner == null || entries.size() >= MAX_PENDING_RESTORES) return false;
        long key = pos.asLong();
        if (entries.containsKey(key)) return false;
        return record(pos, original, owner, AliceMOD.PRINCESS_MATTER.get().defaultBlockState());
    }

    /** Journal an arbitrary world replacement so archive restores only blocks still owned by the Princess. */
    public boolean record(BlockPos pos, BlockState original, UUID owner, BlockState replacement) {
        if (pos == null || original == null || owner == null || replacement == null || entries.size() >= MAX_PENDING_RESTORES) return false;
        long key = pos.asLong();
        if (entries.containsKey(key)) return false;
        entries.put(key, new Entry(pos.immutable(), original, owner, false, replacement));
        ownerCounts.merge(owner, 1, Integer::sum);
        setDirty();
        return true;
    }

    public void beginRestore(UUID owner, ServerLevel level) {
        if (owner == null) return;
        boolean changed = false;
        for (Map.Entry<Long, Entry> value : entries.entrySet()) {
            Entry e = value.getValue();
            if (owner.equals(e.owner()) && !e.restoreWhenLoaded()) {
                value.setValue(new Entry(e.pos(), e.state(), e.owner(), true, e.replacement()));
                changed = true;
            }
        }
        if (changed) setDirty();
        restoreLoadedChunks(level);
    }

    public void restoreLoadedChunk(ServerLevel level, ChunkPos chunk) {
        if (level == null || chunk == null) return;
        boolean changed = false;
        Iterator<Map.Entry<Long, Entry>> iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            Entry e = iterator.next().getValue();
            if (!e.restoreWhenLoaded() || !new ChunkPos(e.pos()).equals(chunk)) continue;
            if (level.getBlockState(e.pos()).equals(e.replacement()) && !isPlayerPlaced(e.pos())) {
                level.setBlock(e.pos(), e.state(), 3);
            }
            // If a player placed a block here after the Princess changed it (even the same
            // block state), do not overwrite their work when the Actor is archived.
            iterator.remove();
            ownerCounts.computeIfPresent(e.owner(), (owner, count) -> count <= 1 ? null : count - 1);
            changed = true;
        }
        if (changed) setDirty();
    }

    private void restoreLoadedChunks(ServerLevel level) {
        Set<ChunkPos> loaded = new HashSet<>();
        for (Entry e : entries.values()) if (e.restoreWhenLoaded() && level.hasChunkAt(e.pos())) loaded.add(new ChunkPos(e.pos()));
        for (ChunkPos pos : loaded) restoreLoadedChunk(level, pos);
    }

    @SubscribeEvent public static void onPlayerPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() instanceof net.minecraft.world.entity.player.Player
                && event.getLevel() instanceof ServerLevel level) {
            BlockPos pos = event.getPos();
            PrincessTerrainSavedData data = get(level);
            // Keep the existing natural-terrain exclusion, and additionally remember edits
            // to a currently journaled Princess block regardless of the material placed.
            if (isTerrainCandidate(event.getPlacedBlock()) || data.hasJournalEntry(pos)) data.markPlayerPlaced(pos);
        }
    }

    @SubscribeEvent public static void onPlayerBreak(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level) get(level).markPlayerBroken(event.getPos());
    }

    @SubscribeEvent public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level) get(level).restoreLoadedChunk(level, event.getChunk().getPos());
    }

    private static boolean isTerrainCandidate(BlockState state) {
        return state.is(net.minecraft.world.level.block.Blocks.STONE)
                || state.is(net.minecraft.world.level.block.Blocks.DEEPSLATE)
                || state.is(net.minecraft.world.level.block.Blocks.DIRT)
                || state.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)
                || state.is(net.minecraft.world.level.block.Blocks.COARSE_DIRT)
                || state.is(net.minecraft.world.level.block.Blocks.ROOTED_DIRT)
                || state.is(net.minecraft.world.level.block.Blocks.ANDESITE)
                || state.is(net.minecraft.world.level.block.Blocks.DIORITE)
                || state.is(net.minecraft.world.level.block.Blocks.GRANITE)
                || state.is(net.minecraft.world.level.block.Blocks.COBBLESTONE)
                || state.is(net.minecraft.world.level.block.Blocks.MOSS_BLOCK)
                || state.is(net.minecraft.world.level.block.Blocks.TUFF)
                || state.is(net.minecraft.world.level.block.Blocks.CALCITE)
                || state.is(net.minecraft.world.level.block.Blocks.SAND)
                || state.is(net.minecraft.world.level.block.Blocks.RED_SAND)
                || state.is(net.minecraft.world.level.block.Blocks.GRAVEL)
                || state.is(net.minecraft.world.level.block.Blocks.NETHERRACK)
                || state.is(net.minecraft.world.level.block.Blocks.END_STONE);
    }

    private static void writeState(CompoundTag tag, BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        tag.putString("Block", id.toString());
        CompoundTag props = new CompoundTag();
        for (Property<?> property : state.getProperties()) writeProperty(props, state, property);
        tag.put("Properties", props);
    }
    private static <T extends Comparable<T>> void writeProperty(CompoundTag tag, BlockState state, Property<T> property) {
        tag.putString(property.getName(), property.getName(state.getValue(property)));
    }
    private static BlockState readState(CompoundTag tag) {
        ResourceLocation id = ResourceLocation.tryParse(tag.getString("Block"));
        if (id == null) return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        Block block = BuiltInRegistries.BLOCK.get(id);
        BlockState state = block.defaultBlockState();
        CompoundTag props = tag.getCompound("Properties");
        for (Property<?> property : state.getProperties()) if (props.contains(property.getName()))
            state = applyProperty(state, property, props.getString(property.getName()));
        return state;
    }
    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(parsed -> state.setValue(property, parsed)).orElse(state);
    }
}
