package net.teramods.alicemod.sovereign;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.util.PrincessCombat;
import net.teramods.alicemod.network.AliceVfxPacket;
import net.teramods.alicemod.network.NetworkHandler;
import net.teramods.alicemod.diagnostics.ServerPerformanceDiagnostics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-authoritative world-end controller driven by the independent Princess Actor clock.
 * Terrain conversion, digital-tornado visuals and entity erasure are separate systems: entities are
 * registered for digital erasure ONLY when their AABB intersects the expanding shockwave shell.
 */
public final class NamelessWorldEndController {
    public static final int SHOCKWAVE_PERIOD = 200;
    public static final int SHOCKWAVE_DURATION = 30;
    // Keep the same 512-block conversion, but spread per-column world writes across ticks.
    // This caps the worst-case synchronous block work without lowering the final affected area.
    private static final int SURFACE_COLUMNS_PER_TICK = 3072;
    private static final int COLUMNS_PER_CHUNK_SLICE = 64;
    private static final int DEEP_RIFT_BLOCKS_PER_TICK = 256;
    private static final double WORLD_RADIUS = 512.0D;
    private static final double WORLD_RADIUS_SQR = WORLD_RADIUS * WORLD_RADIUS;
    private static final int VOID_RIFT_CHANCE_MASK = 0x1FF; // sparse, deep scars; all surface columns still become corrupted
    // A deterministic center-out spiral avoids rebuilding and sorting a 4,225-entry chunk list every pulse.
    private static final int CHUNK_SCAN_CHECKS_PER_TICK = 128;
    private static final ChunkOffset[] CHUNK_SCAN_ORDER = buildChunkScanOrder();
    private static final int BLOCK_UPDATE_FLAGS = Block.UPDATE_CLIENTS;

    private static final BlockState[] VOID_PALETTE = {
            Blocks.SCULK.defaultBlockState(), Blocks.CRYING_OBSIDIAN.defaultBlockState(),
            Blocks.OBSIDIAN.defaultBlockState(), Blocks.BLACKSTONE.defaultBlockState(),
            Blocks.MAGMA_BLOCK.defaultBlockState(), Blocks.BASALT.defaultBlockState(),
            Blocks.DEEPSLATE.defaultBlockState(), Blocks.NETHERRACK.defaultBlockState()
    };
    private static final Map<UUID, WaveState> ACTIVE = new HashMap<>();

    private NamelessWorldEndController() { }

    private static final class ChunkTask {
        private final int chunkX, chunkZ;
        private final double originX, originZ;
        private final long cycle;
        private final int sequence;
        private int columnCursor;
        private ChunkTask(int chunkX, int chunkZ, double originX, double originZ, long cycle, int sequence) {
            this.chunkX = chunkX; this.chunkZ = chunkZ; this.originX = originX; this.originZ = originZ;
            this.cycle = cycle; this.sequence = sequence;
        }
        private int chunkX() { return chunkX; }
        private int chunkZ() { return chunkZ; }
        private double originX() { return originX; }
        private double originZ() { return originZ; }
        private long cycle() { return cycle; }
        private int sequence() { return sequence; }
    }
    private record ChunkOffset(int dx, int dz, double distanceSq) { }
    private record ShockwaveCandidate(LivingEntity target, double minDistance, double maxDistance) { }
    private static final class DeepRiftTask {
        private final int x, z, minY;
        private int y;
        private DeepRiftTask(int x, int z, int y, int minY) {
            this.x = x; this.z = z; this.y = y; this.minY = minY;
        }
    }
    private static final class WaveState {
        private final double originX;
        private final double originZ;
        private boolean ritualProtectionStarted;
        private long lastPulseCycle = Long.MIN_VALUE;
        private long lastFullChunkScanTick = Long.MIN_VALUE;
        private int scanCursor;
        private int taskSequence;
        private long candidateCycle = Long.MIN_VALUE;
        private int candidateCursor;
        private List<ShockwaveCandidate> shockwaveCandidates = List.of();
        private final ArrayDeque<ChunkTask> pending = new ArrayDeque<>();
        private final Set<Long> pendingChunkKeys = new HashSet<>();
        private final Set<Long> processedChunkKeys = new HashSet<>();
        private final ArrayDeque<DeepRiftTask> deepRifts = new ArrayDeque<>();
        // Begin at the original throughput. Slow controller ticks lower the budget; cheap
        // ticks ramp it back up. Queued work is never discarded, so the final affected area
        // and depth stay unchanged while expensive sections are spread over more ticks.
        private int surfaceColumnsPerTick = SURFACE_COLUMNS_PER_TICK;
        private int deepBlocksPerTick = DEEP_RIFT_BLOCKS_PER_TICK;
        // "Actor present" is not the same as "summon region prepared". These flags
        // describe the first loaded-chunk sweep and the completion of all work queued
        // by that sweep. Later newly-loaded chunks continue to be processed normally.
        private boolean initialChunkSweepFinished;
        private boolean initialRegionPrepared;
        private WaveState(double x, double z) { originX = x; originZ = z; }

        private void adaptWorkBudget(long elapsedNanos) {
            if (elapsedNanos >= 24_000_000L) {
                surfaceColumnsPerTick = Math.max(512, (surfaceColumnsPerTick * 3) / 4);
                deepBlocksPerTick = Math.max(32, (deepBlocksPerTick * 3) / 4);
            } else if (elapsedNanos >= 14_000_000L) {
                surfaceColumnsPerTick = Math.max(512, (surfaceColumnsPerTick * 7) / 8);
                deepBlocksPerTick = Math.max(32, (deepBlocksPerTick * 7) / 8);
            } else if (elapsedNanos < 8_000_000L) {
                surfaceColumnsPerTick = Math.min(SURFACE_COLUMNS_PER_TICK,
                        surfaceColumnsPerTick + 64);
                deepBlocksPerTick = Math.min(DEEP_RIFT_BLOCKS_PER_TICK,
                        deepBlocksPerTick + 8);
            }
        }
    }

    private static ChunkOffset[] buildChunkScanOrder() {
        int radius = (int)Math.ceil(WORLD_RADIUS / 16.0D);
        List<ChunkOffset> offsets = new ArrayList<>((radius * 2 + 1) * (radius * 2 + 1));
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                double x = dx * 16.0D + 8.0D;
                double z = dz * 16.0D + 8.0D;
                double distanceSq = x * x + z * z;
                if (distanceSq <= WORLD_RADIUS_SQR) offsets.add(new ChunkOffset(dx, dz, distanceSq));
            }
        }
        offsets.sort(Comparator.comparingDouble(ChunkOffset::distanceSq));
        return offsets.toArray(ChunkOffset[]::new);
    }

    /** Called once per authoritative server tick for the real SavedData Actor, never the render-only carrier. */
    public static void tick(ServerLevel level, UUID actorId, double x, double y, double z, long logicalTick,
                             boolean arrivalSequenceActive, int arrivalActionTicks) {
        if (level == null || actorId == null || logicalTick <= 0L) return;
        long perfStarted = ServerPerformanceDiagnostics.beginSubsystemTiming();
        long controllerStartedNanos = System.nanoTime();
        int workUnits = 0;
        WaveState state = null;
        try {
            state = ACTIVE.computeIfAbsent(actorId, ignored -> new WaveState(x, z));
            if (!state.ritualProtectionStarted && arrivalSequenceActive) {
                state.ritualProtectionStarted = true;
                if (arrivalActionTicks < NamelessRitualProtection.CINEMATIC_DURATION_TICKS) {
                    NamelessRitualProtection.begin(level, actorId, state.originX, state.originZ,
                            Math.max(0, arrivalActionTicks));
                }
            }

            // The 4,225 candidate chunk positions are scanned incrementally, center-out. Only
            // already-loaded chunks are queued; there is no forced generation or synchronous sort.
            scanLoadedChunks(level, state, logicalTick);

            long cycle = Math.floorDiv(logicalTick - 1L, SHOCKWAVE_PERIOD);
            int phase = (int)Math.floorMod(logicalTick - 1L, SHOCKWAVE_PERIOD);
            if (phase == 0 && state.lastPulseCycle != cycle) {
                state.lastPulseCycle = cycle;
                prepareShockwaveCandidates(level, state, actorId, y, cycle);
                beginWorldEndPulse(level, state.originX, state.originZ, y, cycle);
            }
            if (phase > 0 && phase <= SHOCKWAVE_DURATION) {
                double previousRadius = shockwaveRadius(phase - 1);
                double currentRadius = shockwaveRadius(phase);
                registerShockwaveContacts(level, state, actorId, previousRadius, currentRadius, cycle);
                if (phase == SHOCKWAVE_DURATION) {
                    state.shockwaveCandidates = List.of();
                    state.candidateCursor = 0;
                }
            }
            workUnits = processChunkBudget(level, state);
            if (!state.initialRegionPrepared && state.initialChunkSweepFinished
                    && state.pending.isEmpty() && state.deepRifts.isEmpty()) {
                state.initialRegionPrepared = true;
                AliceMOD.LOGGER.info("[PRINCESS_REGION] initial summon-region preparation completed: actor={} radiusBlocks={} loadedChunkSweep={} pendingSurface=0 pendingDeep=0 tick={}",
                        actorId, (int)WORLD_RADIUS, CHUNK_SCAN_ORDER.length, logicalTick);
            }
        } finally {
            if (state != null) state.adaptWorkBudget(System.nanoTime() - controllerStartedNanos);
            ServerPerformanceDiagnostics.endSubsystemTiming(
                    ServerPerformanceDiagnostics.Subsystem.WORLD_END_TICK, perfStarted, workUnits);
        }
    }

    private static double shockwaveRadius(int phase) {
        double progress = Mth.clamp(phase / (double)SHOCKWAVE_DURATION, 0.0D, 1.0D);
        double eased = 1.0D - Math.pow(1.0D - progress, 2.25D);
        return WORLD_RADIUS * eased;
    }

    /** Snapshot the affected living entities once per 10-second pulse instead of re-querying an expanding million-block AABB 30 times. */
    private static void prepareShockwaveCandidates(ServerLevel level, WaveState state, UUID actorId,
                                                    double originY, long cycle) {
        double minY = Math.max(level.getMinBuildHeight(), originY - 3.0D);
        double maxY = Math.min(level.getMaxBuildHeight(), originY + 70.0D);
        AABB search = new AABB(state.originX - WORLD_RADIUS - 8.0D, minY,
                state.originZ - WORLD_RADIUS - 8.0D, state.originX + WORLD_RADIUS + 8.0D,
                maxY, state.originZ + WORLD_RADIUS + 8.0D);
        List<ShockwaveCandidate> candidates = new ArrayList<>();
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, search,
                living -> living != null && living.isAlive() && !living.isRemoved())) {
            if (target.getUUID().equals(actorId) || PrincessCombat.isFriendlyActor(actorId, target)
                    || NamelessAegisProtection.isDeathProtected(target)
                    || SovereignDigitalErasureService.isActive(target.getUUID())) continue;
            AABB box = target.getBoundingBox();
            if (box.maxY < minY || box.minY > maxY) continue;
            double minDx = state.originX < box.minX ? box.minX - state.originX
                    : state.originX > box.maxX ? state.originX - box.maxX : 0.0D;
            double minDz = state.originZ < box.minZ ? box.minZ - state.originZ
                    : state.originZ > box.maxZ ? state.originZ - box.maxZ : 0.0D;
            double maxDx = Math.max(Math.abs(box.minX - state.originX), Math.abs(box.maxX - state.originX));
            double maxDz = Math.max(Math.abs(box.minZ - state.originZ), Math.abs(box.maxZ - state.originZ));
            candidates.add(new ShockwaveCandidate(target, Math.sqrt(minDx * minDx + minDz * minDz),
                    Math.sqrt(maxDx * maxDx + maxDz * maxDz)));
        }
        candidates.sort(Comparator.comparingDouble(ShockwaveCandidate::minDistance));
        state.shockwaveCandidates = candidates;
        state.candidateCursor = 0;
        state.candidateCycle = cycle;
    }

    /** Process each entity only once as the physical 70-block-high shockwave shell reaches it. */
    private static void registerShockwaveContacts(ServerLevel level, WaveState state, UUID actorId,
                                                   double previousRadius, double currentRadius, long cycle) {
        if (state.candidateCycle != cycle || currentRadius <= previousRadius) return;
        List<ShockwaveCandidate> candidates = state.shockwaveCandidates;
        while (state.candidateCursor < candidates.size()) {
            ShockwaveCandidate candidate = candidates.get(state.candidateCursor);
            if (candidate.minDistance() - 0.15D > currentRadius) break;
            state.candidateCursor++;
            if (candidate.maxDistance() + 0.15D < previousRadius) continue;
            LivingEntity target = candidate.target();
            if (target.isRemoved() || !target.isAlive() || target.level() != level
                    || target.getUUID().equals(actorId) || PrincessCombat.isFriendlyActor(actorId, target)
                    || NamelessAegisProtection.isDeathProtected(target)
                    || SovereignDigitalErasureService.isActive(target.getUUID())) continue;
            if (target instanceof net.minecraft.server.level.ServerPlayer player
                    && NamelessRitualProtection.shouldProtect(player)) continue;
            if (SovereignDigitalErasureService.begin(level, target, actorId, cycle)) {
                SovereignPrincessDropPolicy.markVictim(target);
            }
        }
    }

    /** Scan a fixed number of deterministic chunk offsets per tick; rescan every pulse for newly-loaded chunks. */
    private static void scanLoadedChunks(ServerLevel level, WaveState state, long logicalTick) {
        if (state.scanCursor >= CHUNK_SCAN_ORDER.length) {
            if (state.lastFullChunkScanTick != Long.MIN_VALUE
                    && logicalTick - state.lastFullChunkScanTick < SHOCKWAVE_PERIOD) return;
            state.scanCursor = 0;
        }
        int stop = Math.min(CHUNK_SCAN_ORDER.length, state.scanCursor + CHUNK_SCAN_CHECKS_PER_TICK);
        int centerX = Mth.floor(state.originX) >> 4;
        int centerZ = Mth.floor(state.originZ) >> 4;
        while (state.scanCursor < stop) {
            ChunkOffset offset = CHUNK_SCAN_ORDER[state.scanCursor++];
            int chunkX = centerX + offset.dx();
            int chunkZ = centerZ + offset.dz();
            if (level.getChunkSource().getChunkNow(chunkX, chunkZ) == null) continue;
            long key = chunkKey(chunkX, chunkZ);
            if (state.processedChunkKeys.contains(key) || !state.pendingChunkKeys.add(key)) continue;
            state.pending.addLast(new ChunkTask(chunkX, chunkZ, state.originX, state.originZ,
                    Math.max(0L, logicalTick / SHOCKWAVE_PERIOD), state.taskSequence++));
        }
        if (state.scanCursor >= CHUNK_SCAN_ORDER.length) {
            state.lastFullChunkScanTick = logicalTick;
            if (!state.initialChunkSweepFinished) {
                state.initialChunkSweepFinished = true;
                AliceMOD.LOGGER.info("[PRINCESS_REGION] initial loaded-chunk sweep finished: cursor={} actorOrigin=({}, {}) tick={}",
                        CHUNK_SCAN_ORDER.length, state.originX, state.originZ, logicalTick);
            }
        }
    }

    private static void beginWorldEndPulse(ServerLevel level, double x, double z, double y, long cycle) {
        // Modify Minecraft's actual world state rather than painting a camera overlay.
        level.setDayTime(18000L);
        level.setWeatherParameters(0, 240000, true, true);
        level.playSound(null, x, level.getMinBuildHeight() + 48.0D, z,
                SoundEvents.WITHER_SPAWN, SoundSource.WEATHER, 2.4F, 0.46F);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, x, y + 2.0D, z, 2, 0.0D, 0.0D, 0.0D, 0.0D);
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, x, y + 2.0D, z, 220, 30.0D, 7.0D, 30.0D, 0.045D);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, x, y + 5.0D, z, 180, 36.0D, 10.0D, 36.0D, 0.028D);
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, x, y + 2.0D, z, 120, 24.0D, 5.0D, 24.0D, 0.018D);
        level.sendParticles(ParticleTypes.ASH, x, y + 22.0D, z, 320, 62.0D, 18.0D, 62.0D, 0.014D);
        level.sendParticles(ParticleTypes.DRAGON_BREATH, x, y + 6.0D, z, 200, 38.0D, 8.0D, 38.0D, 0.02D);
        // The requested tornado is a single batched client mesh, not hundreds of ticking FallingBlock entities.
        NetworkHandler.sendVfx(level, new Vec3(x, y + 38.0D, z), 256.0D,
                new AliceVfxPacket(11, x, y + 38.0D, z, 0.0D, 0.0D, 0.0D,
                        76.0F, 82.0F, (int)(cycle * 0x45D9F3B + (long)level.getGameTime())));
    }

    private static int processChunkBudget(ServerLevel level, WaveState state) {
        int columnBudget = Math.max(512, Math.min(SURFACE_COLUMNS_PER_TICK, state.surfaceColumnsPerTick));
        int remainingColumns = columnBudget;
        while (remainingColumns > 0 && !state.pending.isEmpty()) {
            ChunkTask task = state.pending.removeFirst();
            long key = chunkKey(task.chunkX(), task.chunkZ());
            var chunk = level.getChunkSource().getChunkNow(task.chunkX(), task.chunkZ());
            if (chunk == null) {
                state.pendingChunkKeys.remove(key);
                continue;
            }
            int slice = Math.min(COLUMNS_PER_CHUNK_SLICE, Math.min(remainingColumns, 256 - task.columnCursor));
            int end = task.columnCursor + slice;
            corruptChunkColumns(level, chunk.getPos(), task, state, task.columnCursor, end);
            task.columnCursor = end;
            remainingColumns -= slice;
            if (task.columnCursor < 256) {
                // Round-robin partial chunks so one dense region cannot monopolize a tick.
                state.pending.addLast(task);
            } else {
                state.pendingChunkKeys.remove(key);
                state.processedChunkKeys.add(key);
                // Terrain particles are an atmospheric accent, not one packet per chunk/tick.
                // The world-end pulse and tornado carry the continuous visual language.
                if ((task.sequence() & 3) == 0) emitChunkCorruptionAccent(level, chunk.getPos());
            }
        }
        int deepBudget = Math.max(32, Math.min(DEEP_RIFT_BLOCKS_PER_TICK, state.deepBlocksPerTick));
        int deepRiftBlocks = processDeepRiftBudget(level, state, deepBudget);
        return (columnBudget - remainingColumns) + deepRiftBlocks;
    }

    /** One full surface layer across every loaded column in the 512-block area, plus rare deep tears. */
    private static void corruptChunkColumns(ServerLevel level, ChunkPos chunk, ChunkTask task, WaveState waveState,
                                            int fromColumn, int toColumn) {
        int minX = chunk.getMinBlockX();
        int minZ = chunk.getMinBlockZ();
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        BlockState matter = AliceMOD.PRINCESS_MATTER.get().defaultBlockState();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int column = fromColumn; column < toColumn; column++) {
                int localX = column >>> 4;
                int localZ = column & 15;
                int x = minX + localX;
                int z = minZ + localZ;
                double dx = x + 0.5D - task.originX();
                double dz = z + 0.5D - task.originZ();
                if (dx * dx + dz * dz > WORLD_RADIUS_SQR) continue;
                int surfaceY = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                if (surfaceY <= minY) continue;
                cursor.set(x, surfaceY - 1, z);
                if (level.getBlockEntity(cursor) != null) continue;
                BlockState current = level.getBlockState(cursor);
                if (current.isAir()) continue;
                long hash = mix(((long)x << 32) ^ (z & 0xFFFFFFFFL));
                // Every exposed surface column is overwritten by the bespoke Princess matter material.
                if (!current.equals(matter)) level.setBlock(cursor, matter, BLOCK_UPDATE_FLAGS);
                if ((hash & 7L) == 0L && surfaceY - 2 > minY) {
                    cursor.set(x, surfaceY - 2, z);
                    BlockState underState = level.getBlockState(cursor);
                    if (!underState.isAir() && level.getBlockEntity(cursor) == null) {
                        BlockState corrupted = VOID_PALETTE[(int)((hash >>> 8) & 7L)];
                        if (!underState.equals(corrupted)) level.setBlock(cursor, corrupted, BLOCK_UPDATE_FLAGS);
                    }
                }
                if ((hash & VOID_RIFT_CHANCE_MASK) == 0L) {
                    waveState.deepRifts.addLast(new DeepRiftTask(x, z, surfaceY - 2, minY));
                }
                if ((hash & 0x7FL) == 0x21L) {
                    int spike = 10 + (int)((hash >>> 13) & 15L);
                    for (int dy = 0; dy < spike && surfaceY + dy < maxY - 1; dy++) {
                        cursor.set(x, surfaceY + dy, z);
                        if (level.getBlockEntity(cursor) != null) break;
                        BlockState spikeState = VOID_PALETTE[(int)((hash + dy) & 7L)];
                        if (!level.getBlockState(cursor).equals(spikeState)) level.setBlock(cursor, spikeState, BLOCK_UPDATE_FLAGS);
                    }
                }
            }
    }

    /** Deep void tears keep the same final depth, but their vertical block writes are time-sliced. */
    private static int processDeepRiftBudget(ServerLevel level, WaveState state, int blockBudget) {
        int processed = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        while (processed < blockBudget && !state.deepRifts.isEmpty()) {
            DeepRiftTask task = state.deepRifts.removeFirst();
            int slice = Math.min(64, blockBudget - processed);
            int used = 0;
            while (used < slice && task.y >= task.minY) {
                if (!level.hasChunkAt(cursor.set(task.x, task.y, task.z))) {
                    state.deepRifts.addLast(task);
                    break;
                }
                if (level.getBlockEntity(cursor) != null) { task.y = task.minY - 1; break; }
                BlockState block = level.getBlockState(cursor);
                if (!block.isAir()) level.setBlock(cursor, Blocks.AIR.defaultBlockState(), BLOCK_UPDATE_FLAGS);
                task.y--;
                used++;
            }
            processed += Math.max(1, used);
            if (task.y >= task.minY && level.hasChunkAt(new BlockPos(task.x, task.y, task.z))) {
                state.deepRifts.addLast(task);
            }
        }
        return processed;
    }

    private static void emitChunkCorruptionAccent(ServerLevel level, ChunkPos chunk) {
        int x = chunk.getMinBlockX() + 8;
        int z = chunk.getMinBlockZ() + 8;
        int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, x + 0.5D, surface + 2.0D, z + 0.5D,
                48, 12.0D, 3.0D, 12.0D, 0.025D);
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, x + 0.5D, surface + 1.0D, z + 0.5D,
                40, 10.0D, 2.0D, 10.0D, 0.045D);
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long)chunkX << 32) ^ (chunkZ & 0xFFFFFFFFL);
    }

    private static long mix(long value) {
        long z = value;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** True only after the first 512-block loaded-chunk sweep and all work it queued have drained. */
    public static boolean isInitialRegionPrepared(UUID actorId) {
        if (actorId == null) return false;
        WaveState state = ACTIVE.get(actorId);
        return state != null && state.initialRegionPrepared;
    }

    /** A compact diagnostic for the Companion monitor; read only on the server thread. */
    public static String initialRegionStatus(UUID actorId) {
        if (actorId == null) return "NO_ACTOR";
        WaveState state = ACTIVE.get(actorId);
        if (state == null) return "NOT_STARTED";
        if (state.initialRegionPrepared) return "READY";
        return "PREPARING:scan=" + state.scanCursor + "/" + CHUNK_SCAN_ORDER.length
                + ",surface=" + state.pending.size() + ",deep=" + state.deepRifts.size();
    }

    public static void stop(UUID actorId) { if (actorId != null) ACTIVE.remove(actorId); }
    public static void clear() { ACTIVE.clear(); }
}
