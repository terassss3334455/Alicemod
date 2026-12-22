package net.teramods.alicemod.sovereign.actor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AliceMOD-owned independent Actor store and scheduler.
 *
 * This class intentionally has no Minecraft, Forge, Entity, health, damage,
 * death, world, or rendering references. The Actor is a pure immutable record
 * held outside the level's Entity registries. It supports a standalone daemon
 * clock for isolated use and a threadless inline clock for the live Princess
 * authority. The production server adapter advances the inline clock and keeps
 * all world reads/writes on the Minecraft server thread.
 *
 * This is an AliceMOD implementation of the Actor-only architecture. It has no
 * Rulersmod or AJCE package/JAR dependency.
 */
public final class SovereignActorRuntime implements AutoCloseable {
    private static final SovereignActorRuntime INSTANCE = new SovereignActorRuntime();
    private static final int FILE_MAGIC = 0x414C5052; // ALPR
    private static final int FILE_VERSION = 2;
    private static final int DIGEST_BYTES = 32;
    private static final long TICK_PERIOD_MILLIS = 50L;
    private static final int MAX_QUEUED_COMMANDS = 16;
    private static final int MAX_FILE_BYTES = 8192;

    public enum Presence { PRESENT, SUSPENDED }
    public enum CommandKind { REASSERT_PRESENCE }

    /** Immutable, Minecraft-independent canonical presence snapshot. */
    public record Snapshot(UUID id, Presence presence, String dimension,
                           double x, double y, double z, float yaw, float pitch,
                           long worldTick, long runtimeTick,
                           int action, int actionTicks, int introTicks, int cooldown,
                           int phase, int terrainCursor, int projectileCursor,
                           UUID targetId) {
        public Snapshot {
            if (id == null) throw new IllegalArgumentException("Actor id is required");
            if (presence == null) presence = Presence.SUSPENDED;
            if (dimension == null || dimension.isBlank()) dimension = "minecraft:overworld";
            if (!Double.isFinite(x)) x = 0.0D;
            if (!Double.isFinite(y)) y = 0.0D;
            if (!Double.isFinite(z)) z = 0.0D;
            if (!Float.isFinite(yaw)) yaw = 0.0F;
            if (!Float.isFinite(pitch)) pitch = 0.0F;
            worldTick = Math.max(0L, worldTick);
            runtimeTick = Math.max(0L, runtimeTick);
            action = clamp(action, 0, 11); // Must preserve all Princess actions 0-11.
            actionTicks = clamp(actionTicks, 0, 10000);
            introTicks = clamp(introTicks, 0, 1200);
            cooldown = clamp(cooldown, 0, 12000);
            phase = clamp(phase, 1, 3);
            terrainCursor = Math.max(0, terrainCursor);
            projectileCursor = Math.max(0, projectileCursor);
        }

        public Snapshot withRuntimeTick(long tick) {
            return new Snapshot(id, presence, dimension, x, y, z, yaw, pitch,
                    worldTick, tick, action, actionTicks, introTicks, cooldown,
                    phase, terrainCursor, projectileCursor, targetId);
        }

        public Snapshot withPresence(Presence next) {
            return new Snapshot(id, next, dimension, x, y, z, yaw, pitch,
                    worldTick, runtimeTick, action, actionTicks, introTicks, cooldown,
                    phase, terrainCursor, projectileCursor, targetId);
        }
    }

    public record Command(UUID actorId, CommandKind kind, long runtimeTick) { }

    private final AtomicReference<Snapshot> canonical = new AtomicReference<>();
    private final AtomicLong runtimeClock = new AtomicLong();
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean reassertQueued = new AtomicBoolean();
    private final AtomicBoolean dirty = new AtomicBoolean();
    private final ConcurrentLinkedQueue<Command> commands = new ConcurrentLinkedQueue<>();
    private final Object persistenceLock = new Object();
    private volatile ScheduledExecutorService scheduler;
    private volatile boolean inlineMode;
    private volatile Path persistenceFile;
    private volatile String lastFailure = "";
    private volatile long tickFailures;
    private volatile long persistenceGeneration;
    private volatile String lastLoadRecovery = "";

    private SovereignActorRuntime() { }
    public static SovereignActorRuntime get() { return INSTANCE; }

    /**
     * Start or recover the standalone scheduler without clearing an existing Actor.
     * Kept for deterministic standalone use and tests. The live Princess authority
     * uses ensureRunningInline so its clock cannot be killed by foreign thread guards.
     */
    public synchronized boolean ensureRunning(Path file) {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "ensureRunning")) return false;
        if (file == null) {
            lastFailure = "Actor persistence path is unavailable";
            return false;
        }
        Path normalized = file.toAbsolutePath().normalize();
        if (running.get() && !inlineMode && scheduler != null && !scheduler.isShutdown()
                && !scheduler.isTerminated() && normalized.equals(persistenceFile)) return true;

        if (inlineMode) {
            running.set(false);
            inlineMode = false;
        }
        if (scheduler != null) stopScheduler();
        if (!normalized.equals(persistenceFile)) {
            persistenceGeneration = 0L;
            persistenceFile = normalized;
            canonical.set(load(normalized));
            Snapshot loaded = canonical.get();
            runtimeClock.set(loaded == null ? 0L : loaded.runtimeTick());
        } else if (canonical.get() == null) {
            canonical.set(load(normalized));
            Snapshot loaded = canonical.get();
            runtimeClock.set(loaded == null ? 0L : loaded.runtimeTick());
        }

        try {
            ThreadFactory factory = task -> {
                Thread thread = new Thread(task, "AliceMOD-Sovereign-ActorClock");
                thread.setDaemon(true);
                thread.setUncaughtExceptionHandler((ignored, failure) -> {
                    tickFailures++;
                    lastFailure = failure.getClass().getName() + ":" + String.valueOf(failure.getMessage());
                });
                return thread;
            };
            ScheduledExecutorService service = Executors.newSingleThreadScheduledExecutor(factory);
            scheduler = service;
            running.set(true);
            service.scheduleAtFixedRate(this::safeTick, TICK_PERIOD_MILLIS,
                    TICK_PERIOD_MILLIS, TimeUnit.MILLISECONDS);
            lastFailure = lastLoadRecovery;
            lastLoadRecovery = "";
            return true;
        } catch (Throwable failure) {
            running.set(false);
            scheduler = null;
            lastFailure = "Actor scheduler start failed: " + failure.getClass().getName()
                    + ":" + String.valueOf(failure.getMessage());
            return false;
        }
    }

    /**
     * Start the same Minecraft-independent Actor store without creating a worker
     * thread. The server-thread adapter advances it once per authoritative tick.
     * This is the production mode used by the Nameless Princess.
     */
    public synchronized boolean ensureRunningInline(Path file) {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "ensureRunningInline")) return false;
        if (file == null) {
            lastFailure = "Actor persistence path is unavailable";
            return false;
        }
        Path normalized = file.toAbsolutePath().normalize();
        if (running.get() && inlineMode && normalized.equals(persistenceFile)) return true;

        if (scheduler != null) stopScheduler();
        if (!normalized.equals(persistenceFile)) {
            persistenceGeneration = 0L;
            persistenceFile = normalized;
            canonical.set(load(normalized));
            Snapshot loaded = canonical.get();
            runtimeClock.set(loaded == null ? 0L : loaded.runtimeTick());
            commands.clear();
            reassertQueued.set(false);
        } else if (canonical.get() == null) {
            canonical.set(load(normalized));
            Snapshot loaded = canonical.get();
            runtimeClock.set(loaded == null ? 0L : loaded.runtimeTick());
        }

        scheduler = null;
        inlineMode = true;
        running.set(true);
        lastFailure = lastLoadRecovery;
        lastLoadRecovery = "";
        return true;
    }

    /** Advance the pure Actor clock on the Minecraft server thread. */
    public void advanceInline() {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "advanceInline")) return;
        if (running.get() && inlineMode) {
            safeTick();
            net.teramods.alicemod.sovereign.aegis.SovereignAegisEngine.acceptActorClock(canonical.get());
        }
    }

    public boolean isInlineMode() {
        return !SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "isInlineMode") && inlineMode;
    }
    public boolean isRunning() {
        return !SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "isRunning") && running.get();
    }
    public long runtimeClock() {
        return SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "runtimeClock") ? 0L : runtimeClock.get();
    }
    public long tickFailures() {
        return SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "tickFailures") ? 0L : tickFailures;
    }
    public String lastFailure() {
        return SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "lastFailure") ? "<access-denied>" : lastFailure;
    }
    public Snapshot snapshot() {
        return SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "snapshot") ? null : canonical.get();
    }

    /** Publish the server-thread's latest world snapshot without exposing world objects to the clock. */
    public void publish(Snapshot worldSnapshot) {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "publish")) return;
        if (worldSnapshot == null) return;
        Snapshot previous = canonical.get();
        long previousClock = previous != null && previous.id().equals(worldSnapshot.id())
                ? previous.runtimeTick() : 0L;
        long clock = Math.max(worldSnapshot.runtimeTick(), Math.max(previousClock, runtimeClock.get()));
        runtimeClock.accumulateAndGet(clock, Math::max);
        canonical.set(new Snapshot(worldSnapshot.id(), worldSnapshot.presence(), worldSnapshot.dimension(),
                worldSnapshot.x(), worldSnapshot.y(), worldSnapshot.z(), worldSnapshot.yaw(), worldSnapshot.pitch(),
                worldSnapshot.worldTick(), clock, worldSnapshot.action(), worldSnapshot.actionTicks(),
                worldSnapshot.introTicks(), worldSnapshot.cooldown(), worldSnapshot.phase(),
                worldSnapshot.terrainCursor(), worldSnapshot.projectileCursor(), worldSnapshot.targetId()));
        dirty.set(true);
    }

    /** Restore an exact, previously committed AEGIS snapshot after a validated rollback or runtime loss. */
    public boolean restoreFromAegis(Snapshot trustedSnapshot) {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "restoreFromAegis")) return false;
        if (trustedSnapshot == null) return false;
        canonical.set(trustedSnapshot);
        runtimeClock.set(trustedSnapshot.runtimeTick());
        dirty.set(true);
        lastFailure = "";
        return true;
    }

    /** Suspend is an administrative archive operation, never a death transition. */
    public boolean suspend(UUID actorId) {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "suspend")) return false;
        if (actorId == null) return false;
        Snapshot previous = canonical.get();
        if (previous == null || !previous.id().equals(actorId)) return false;
        // The durable SUSPENDED marker is committed before the existing Actor mirror is changed.
        // If AEGIS is online but cannot record this critical transition, do not proceed with an archive
        // that could later be confused with a stale PRESENT snapshot.
        if (net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.isOpen()
                && !net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.checkpointSuspended(previous)) {
            lastFailure = "SOVEREIGN AEGIS could not commit the archive marker: "
                    + net.teramods.alicemod.sovereign.aegis.SovereignAegisLedger.lastFailure();
            return false;
        }
        canonical.set(previous.withPresence(Presence.SUSPENDED));
        dirty.set(true);
        return persistNow();
    }

    /** Bounded main-thread command drain. No command contains a Minecraft object reference. */
    public List<Command> drainCommands(int maximum) {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "drainCommands")) return List.of();
        int limit = Math.max(0, Math.min(maximum, MAX_QUEUED_COMMANDS));
        List<Command> result = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            Command command = commands.poll();
            if (command == null) break;
            result.add(command);
            if (command.kind() == CommandKind.REASSERT_PRESENCE) reassertQueued.set(false);
        }
        return List.copyOf(result);
    }

    /** Deterministic test hook; the scheduler's behavior is pure Java. */
    public void tickOnceForTest() {
        if (!SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "tickOnceForTest")) tickInternal();
    }

    private void safeTick() {
        if (!running.get()) return;
        try { tickInternal(); }
        catch (Throwable failure) {
            tickFailures++;
            lastFailure = failure.getClass().getName() + ":" + String.valueOf(failure.getMessage());
        }
    }

    private void tickInternal() {
        long tick = runtimeClock.incrementAndGet();
        Snapshot current = canonical.get();
        if (current != null) {
            canonical.compareAndSet(current, current.withRuntimeTick(tick));
            dirty.set(true);
            if (current.presence() == Presence.PRESENT && tick % 20L == 0L
                    && reassertQueued.compareAndSet(false, true)) {
                commands.offer(new Command(current.id(), CommandKind.REASSERT_PRESENCE, tick));
            }
        }
        if (tick % 100L == 0L && dirty.get()) persistNow();
    }

    public boolean persistNow() {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "persistNow")) return false;
        synchronized (persistenceLock) {
            Path file = persistenceFile;
            Snapshot snapshot = canonical.get();
            if (file == null || snapshot == null) return false;
            Path temporary = file.resolveSibling(file.getFileName().toString() + ".tmp");
            Path backup = file.resolveSibling(file.getFileName().toString() + ".bak");
            long nextGeneration = persistenceGeneration == Long.MAX_VALUE ? Long.MAX_VALUE : persistenceGeneration + 1L;
            try {
                Files.createDirectories(file.getParent());
                byte[] payload;
                try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                     DataOutputStream out = new DataOutputStream(bytes)) {
                    out.writeInt(FILE_MAGIC);
                    out.writeInt(FILE_VERSION);
                    out.writeLong(nextGeneration);
                    writeSnapshot(out, snapshot, Math.max(runtimeClock.get(), snapshot.runtimeTick()));
                    out.flush();
                    payload = bytes.toByteArray();
                }
                byte[] digest = sha256(payload);
                ByteArrayOutputStream envelopeBytes = new ByteArrayOutputStream(payload.length + DIGEST_BYTES);
                envelopeBytes.write(payload);
                envelopeBytes.write(digest);
                byte[] envelope = envelopeBytes.toByteArray();
                Files.write(temporary, envelope, StandardOpenOption.CREATE,
                        StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                    channel.force(true);
                }

                // Preserve only a previous file that independently passes its own format/checksum validation.
                if (Files.isRegularFile(file)) {
                    try {
                        DecodedStore previous = decodeActorStore(file);
                        // A legacy v1 file has no checksum. Keep it readable as the primary
                        // until this write commits, but only rotate checksum-verified v2 files
                        // into the .bak recovery slot.
                        if (previous.generation() > 0L) {
                            Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
                            try (FileChannel backupChannel = FileChannel.open(backup, StandardOpenOption.WRITE)) {
                                backupChannel.force(true);
                            }
                        }
                    } catch (Throwable invalidPreviousPrimary) {
                        // Never overwrite a known-good backup with a corrupt primary.
                    }
                }

                try {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
                }
                persistenceGeneration = nextGeneration;
                dirty.set(false);
                lastFailure = "";
                return true;
            } catch (Throwable failure) {
                lastFailure = "Actor persistence failed: " + failure.getClass().getName()
                        + ":" + String.valueOf(failure.getMessage());
                try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
                return false;
            }
        }
    }

    private static void writeSnapshot(DataOutputStream out, Snapshot snapshot, long effectiveRuntimeTick) throws IOException {
        writeUuid(out, snapshot.id());
        out.writeInt(snapshot.presence().ordinal());
        out.writeUTF(snapshot.dimension());
        out.writeDouble(snapshot.x()); out.writeDouble(snapshot.y()); out.writeDouble(snapshot.z());
        out.writeFloat(snapshot.yaw()); out.writeFloat(snapshot.pitch());
        out.writeLong(snapshot.worldTick()); out.writeLong(effectiveRuntimeTick);
        out.writeInt(snapshot.action()); out.writeInt(snapshot.actionTicks());
        out.writeInt(snapshot.introTicks()); out.writeInt(snapshot.cooldown());
        out.writeInt(snapshot.phase()); out.writeInt(snapshot.terrainCursor());
        out.writeInt(snapshot.projectileCursor());
        out.writeBoolean(snapshot.targetId() != null);
        if (snapshot.targetId() != null) writeUuid(out, snapshot.targetId());
    }

    private byte[] sha256(byte[] data) throws IOException {
        try { return MessageDigest.getInstance("SHA-256").digest(data); }
        catch (NoSuchAlgorithmException impossible) { throw new IOException("SHA-256 unavailable", impossible); }
    }

    private record DecodedStore(Snapshot snapshot, long generation) { }

    private Snapshot load(Path file) {
        if (file == null) return null;
        boolean primaryExists = Files.isRegularFile(file);
        if (!primaryExists) {
            Path backup = file.resolveSibling(file.getFileName().toString() + ".bak");
            if (!Files.isRegularFile(backup)) { lastLoadRecovery = ""; return null; }
            try {
                DecodedStore recovered = decodeActorStore(backup);
                persistenceGeneration = recovered.generation();
                lastLoadRecovery = "Actor store primary missing; recovered from checksum-verified backup";
                return recovered.snapshot();
            } catch (Throwable backupFailure) {
                lastLoadRecovery = "Actor store primary missing and backup invalid: " + describeLoadFailure(backupFailure);
                return null;
            }
        }
        try {
            DecodedStore decoded = decodeActorStore(file);
            persistenceGeneration = decoded.generation();
            lastLoadRecovery = "";
            return decoded.snapshot();
        } catch (Throwable primaryFailure) {
            Path backup = file.resolveSibling(file.getFileName().toString() + ".bak");
            if (Files.isRegularFile(backup)) {
                try {
                    DecodedStore recovered = decodeActorStore(backup);
                    persistenceGeneration = recovered.generation();
                    lastLoadRecovery = "Actor store primary invalid; recovered from backup: " + describeLoadFailure(primaryFailure);
                    return recovered.snapshot();
                } catch (Throwable backupFailure) {
                    lastLoadRecovery = "Actor store primary and backup invalid: " + describeLoadFailure(primaryFailure)
                            + "; backup=" + describeLoadFailure(backupFailure);
                    return null;
                }
            }
            lastLoadRecovery = "Actor persistence load failed: " + describeLoadFailure(primaryFailure);
            return null;
        }
    }

    private DecodedStore decodeActorStore(Path file) throws IOException {
        long size = Files.size(file);
        if (size < 16L || size > MAX_FILE_BYTES) throw new IOException("Invalid Actor store size=" + size);
        byte[] bytes = Files.readAllBytes(file);
        try {
            if (bytes.length < 8) throw new IOException("Actor store header is truncated");
            DataInputStream header = new DataInputStream(new ByteArrayInputStream(bytes));
            int magic = header.readInt();
            int version = header.readInt();
            if (magic != FILE_MAGIC) throw new IOException("Invalid AliceMOD Actor store magic");

            if (version == 1) {
                try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                    in.readInt(); in.readInt();
                    Snapshot snapshot = readSnapshot(in);
                    if (in.available() != 0) throw new IOException("Unexpected legacy Actor store tail");
                    return new DecodedStore(snapshot, 0L);
                }
            }
            if (version != FILE_VERSION) throw new IOException("Unsupported Actor store version=" + version);
            if (bytes.length <= DIGEST_BYTES + 16) throw new IOException("Checksummed Actor store is truncated");
            int payloadLength = bytes.length - DIGEST_BYTES;
            byte[] payload = Arrays.copyOfRange(bytes, 0, payloadLength);
            byte[] storedDigest = Arrays.copyOfRange(bytes, payloadLength, bytes.length);
            if (!MessageDigest.isEqual(sha256(payload), storedDigest)) throw new IOException("Actor store SHA-256 mismatch");
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
                in.readInt();
                if (in.readInt() != FILE_VERSION) throw new IOException("Actor store version changed during validation");
                long generation = in.readLong();
                if (generation < 1L) throw new IOException("Invalid Actor store generation=" + generation);
                Snapshot snapshot = readSnapshot(in);
                if (in.available() != 0) throw new IOException("Unexpected checksummed Actor store tail");
                return new DecodedStore(snapshot, generation);
            }
        } catch (IOException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IOException("Actor store decode failed", failure);
        }
    }

    private static Snapshot readSnapshot(DataInputStream in) throws IOException {
        UUID id = readUuid(in);
        int ordinal = in.readInt();
        if (ordinal < 0 || ordinal >= Presence.values().length) throw new IOException("Invalid presence state=" + ordinal);
        String dimension = in.readUTF();
        double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
        float yaw = in.readFloat(), pitch = in.readFloat();
        long worldTick = in.readLong(), runtimeTick = in.readLong();
        int action = in.readInt(), actionTicks = in.readInt(), introTicks = in.readInt(), cooldown = in.readInt();
        int phase = in.readInt(), terrainCursor = in.readInt(), projectileCursor = in.readInt();
        UUID targetId = in.readBoolean() ? readUuid(in) : null;
        return new Snapshot(id, Presence.values()[ordinal], dimension, x, y, z, yaw, pitch,
                worldTick, runtimeTick, action, actionTicks, introTicks, cooldown,
                phase, terrainCursor, projectileCursor, targetId);
    }

    private static String describeLoadFailure(Throwable failure) {
        return failure.getClass().getSimpleName() + ":" + String.valueOf(failure.getMessage());
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    public long persistenceGeneration() {
        return SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "persistenceGeneration") ? 0L : persistenceGeneration;
    }
    public boolean isDirty() {
        return !SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "isDirty") && dirty.get();
    }

    private synchronized void stopScheduler() {
        running.set(false);
        inlineMode = false;
        ScheduledExecutorService current = scheduler;
        scheduler = null;
        if (current != null) {
            current.shutdownNow();
            try { current.awaitTermination(2L, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }

    @Override public synchronized void close() {
        if (SovereignActorIngressGate.shouldBlock("nameless-princess-actor", "close")) return;
        stopScheduler();
        persistNow();
        commands.clear();
        reassertQueued.set(false);
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
