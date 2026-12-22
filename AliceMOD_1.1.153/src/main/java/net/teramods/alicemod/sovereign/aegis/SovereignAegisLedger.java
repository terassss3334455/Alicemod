package net.teramods.alicemod.sovereign.aegis;

import net.teramods.alicemod.sovereign.PrincessPresenceSavedData;
import net.teramods.alicemod.sovereign.actor.SovereignActorRuntime;
import net.minecraft.core.BlockPos;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Independent, checksummed, dual-location journal for the Princess Actor and its bespoke encounter state.
 * PrincessPresenceSavedData remains the live Minecraft world authority; this ledger is a verified recovery mirror.
 */
public final class SovereignAegisLedger {
    private static final int MAGIC = 0x53414547; // SAEG
    private static final int VERSION = 1;
    private static final int DIGEST_BYTES = 32;
    private static final int MAX_ENVELOPE_BYTES = 16 * 1024;
    private static final long MAX_JOURNAL_BYTES = 2L * 1024L * 1024L;
    private static final int MAX_TOWERS = 20;
    private static final Object LOCK = new Object();

    private static volatile Store worldStore;
    private static volatile Store externalStore;
    private static volatile State latestState;
    private static volatile long latestSequence;
    private static volatile boolean synchronizedCopies;
    private static volatile boolean trustedSnapshot;
    private static volatile boolean repairable;
    private static volatile boolean corrupt;
    private static volatile String lastFailure = "NOT_OPEN";

    private SovereignAegisLedger() { }

    public static boolean open(Path worldDataDirectory, Path externalDirectory) {
        synchronized (LOCK) {
            try {
                if (worldDataDirectory == null || externalDirectory == null) throw new IOException("Ledger directory is null");
                Store world = new Store(worldDataDirectory);
                Store external = new Store(externalDirectory);
                world.open();
                external.open();
                worldStore = world;
                externalStore = external;

                Store.Loaded primary = world.loadLatest();
                Store.Loaded mirror = external.loadLatest();
                corrupt = primary.corrupt || mirror.corrupt;
                trustedSnapshot = false;
                repairable = false;
                synchronizedCopies = false;

                if (primary.record == null && mirror.record == null) {
                    latestState = null;
                    latestSequence = 0L;
                    if (!corrupt) synchronizedCopies = true; // First-ever empty world: bootstrap is allowed.
                    lastFailure = corrupt ? "BOTH_LEDGER_COPIES_UNREADABLE" : "";
                } else if (primary.record != null && mirror.record != null
                        && primary.record.sequence == mirror.record.sequence
                        && MessageDigest.isEqual(primary.record.digest, mirror.record.digest)) {
                    latestState = primary.record.state;
                    latestSequence = primary.record.sequence;
                    trustedSnapshot = true;
                    synchronizedCopies = !corrupt;
                    repairable = corrupt;
                    lastFailure = corrupt ? "VALID_COMMIT_WITH_CORRUPT_TAIL; REPAIR_PENDING" : "";
                } else if (primary.record != null && (mirror.record == null
                        || primary.record.sequence > mirror.record.sequence)) {
                    // The world-local journal is the canonical primary. A missing or older
                    // mirror is an interrupted second write, not a reason to discard the primary.
                    latestState = primary.record.state;
                    latestSequence = primary.record.sequence;
                    trustedSnapshot = true;
                    repairable = true;
                    lastFailure = "PRIMARY_VALID_MIRROR_REPAIR_PENDING";
                } else if (mirror.record != null && (primary.record == null || primary.corrupt)
                        && (!mirror.corrupt || primary.record == null || mirror.record.sequence > primary.record.sequence)) {
                    // Disaster fallback: a clean config mirror can recover a missing/corrupt
                    // world primary. It remains degraded until a new primary commit is written.
                    latestState = mirror.record.state;
                    latestSequence = mirror.record.sequence;
                    trustedSnapshot = true;
                    repairable = true;
                    lastFailure = "CONFIG_MIRROR_FALLBACK_PRIMARY_REBUILD_PENDING";
                } else {
                    latestState = null;
                    latestSequence = Math.max(primary.record == null ? 0L : primary.record.sequence,
                            mirror.record == null ? 0L : mirror.record.sequence);
                    trustedSnapshot = false;
                    synchronizedCopies = false;
                    repairable = false;
                    lastFailure = "DUAL_STORE_CONFLICT_FAIL_CLOSED";
                }
                return true;
            } catch (Throwable failure) {
                worldStore = null;
                externalStore = null;
                latestState = null;
                latestSequence = 0L;
                synchronizedCopies = false;
                trustedSnapshot = false;
                repairable = false;
                corrupt = true;
                lastFailure = failure.getClass().getSimpleName() + ":" + safeMessage(failure);
                return false;
            }
        }
    }

    public static boolean isOpen() { return worldStore != null && externalStore != null; }
    public static boolean isSynchronized() { return isOpen() && synchronizedCopies && !corrupt; }
    public static boolean hasTrustedSnapshot() { return isOpen() && trustedSnapshot && latestState != null; }
    public static boolean canUseLegacyActorBootstrap() {
        return !isOpen() || (synchronizedCopies && latestState == null && !corrupt);
    }
    public static boolean isCorrupt() { return corrupt; }
    public static long latestSequence() { return latestSequence; }
    public static State latestState() { return hasTrustedSnapshot() ? latestState : null; }
    public static String status() {
        if (!isOpen()) return "UNAVAILABLE:" + lastFailure;
        if (!trustedSnapshot && !synchronizedCopies) return "FAILED_CLOSED:" + lastFailure;
        if (synchronizedCopies && !corrupt) return "NORMAL:sequence=" + latestSequence;
        return "DEGRADED:trusted=" + trustedSnapshot + ",repairable=" + repairable + ",sequence=" + latestSequence + ":" + lastFailure;
    }
    public static String lastFailure() { return lastFailure; }

    public static boolean checkpoint(State state) {
        if (state == null || state.actorId == null) return false;
        synchronized (LOCK) {
            Store world = worldStore;
            Store external = externalStore;
            if (world == null || external == null) return false;
            if (!synchronizedCopies && !repairable) {
                lastFailure = "DUAL_STORE_CONFLICT_FAIL_CLOSED";
                return false;
            }
            long sequence = Math.max(latestSequence, Math.max(world.lastSequence(), external.lastSequence())) + 1L;
            try {
                Record record = new Record(sequence, state, encodeBody(sequence, state), null);
                byte[] envelope = envelope(record.body);
                // Commit the world-local primary first. The config mirror is never allowed
                // to move ahead of a failed primary transaction.
                boolean worldOk = world.write(record, envelope);
                if (!worldOk) {
                    synchronizedCopies = false;
                    // Preserve retryability after a transient I/O error. An empty, clean
                    // pair may still establish its first commit; a previously trusted
                    // snapshot remains the recovery anchor.
                    repairable = trustedSnapshot || latestState == null;
                    lastFailure = "PRIMARY_WORLD_JOURNAL_WRITE_FAILED";
                    return false;
                }
                latestState = state;
                latestSequence = sequence;
                trustedSnapshot = true;
                corrupt = false;

                boolean externalOk = external.write(record, envelope);
                if (externalOk) {
                    synchronizedCopies = true;
                    repairable = false;
                    lastFailure = "";
                } else {
                    // The primary commit is durable and authoritative. Keep the game state
                    // change, mark the mirror degraded, and retry it on the next checkpoint.
                    synchronizedCopies = false;
                    repairable = true;
                    lastFailure = "PRIMARY_COMMITTED_CONFIG_MIRROR_PENDING";
                }
                return true;
            } catch (Throwable failure) {
                synchronizedCopies = false;
                repairable = trustedSnapshot || latestState == null;
                lastFailure = failure.getClass().getSimpleName() + ":" + safeMessage(failure);
                return false;
            }
        }
    }

    /** Writes the SUSPENDED marker before the existing archive path changes the world SavedData. */
    public static boolean checkpointSuspended(SovereignActorRuntime.Snapshot actor) {
        if (actor == null) return false;
        State base = latestState;
        if (base == null || !actor.id().equals(base.actorId)) {
            base = new State(actor.id(), false, false, actor.dimension(), actor.x(), actor.y(), actor.z(),
                    actor.x(), actor.y(), actor.z(), actor.yaw(), actor.pitch(), actor.worldTick(),
                    actor.runtimeTick(), PrincessPresenceSavedData.MAX_ENCOUNTER_INTEGRITY, 0, actor.action(), actor.actionTicks(), actor.introTicks(),
                    actor.cooldown(), actor.phase(), actor.terrainCursor(), actor.projectileCursor(),
                    actor.targetId(), null, false, false, 0L, List.of());
        }
        return checkpoint(base.withPresent(false, actor));
    }

    public static State capture(PrincessPresenceSavedData data, SovereignActorRuntime.Snapshot runtime) {
        if (data == null || data.actorId() == null) return null;
        boolean sameActor = runtime != null && data.actorId().equals(runtime.id());
        List<Long> towerLongs = new ArrayList<>();
        for (BlockPos pos : data.towerPositions()) {
            if (pos != null && towerLongs.size() < MAX_TOWERS) towerLongs.add(pos.asLong());
        }
        return new State(data.actorId(), data.isPresent(), data.isDefeated(), data.dimension(),
                data.x(), data.y(), data.z(), data.domainOriginX(), data.domainOriginY(), data.domainOriginZ(),
                data.yaw(), data.pitch(), data.logicalTick(), sameActor ? runtime.runtimeTick() : 0L,
                data.encounterIntegrity(), data.defeatTicks(), data.action(), data.actionTicks(), data.introTicks(),
                data.cooldown(), data.phase(), data.terrainCursor(), data.projectileCursor(), data.targetId(),
                data.finalBlowPlayer(), data.blackArrivalIntro(), data.blackArrivalIntroConsumed(),
                data.nextTowerTick(), towerLongs);
    }

    private static byte[] encodeBody(long sequence, State s) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC); out.writeInt(VERSION); out.writeLong(sequence);
            writeUuid(out, s.actorId); out.writeBoolean(s.present); out.writeBoolean(s.defeated);
            out.writeUTF(s.dimension);
            out.writeDouble(s.x); out.writeDouble(s.y); out.writeDouble(s.z);
            out.writeDouble(s.originX); out.writeDouble(s.originY); out.writeDouble(s.originZ);
            out.writeFloat(s.yaw); out.writeFloat(s.pitch);
            out.writeLong(s.logicalTick); out.writeLong(s.runtimeTick); out.writeLong(s.encounterIntegrity);
            out.writeInt(s.defeatTicks); out.writeInt(s.action); out.writeInt(s.actionTicks); out.writeInt(s.introTicks);
            out.writeInt(s.cooldown); out.writeInt(s.phase); out.writeInt(s.terrainCursor); out.writeInt(s.projectileCursor);
            writeOptionalUuid(out, s.targetId); writeOptionalUuid(out, s.finalBlowPlayer);
            out.writeBoolean(s.blackArrivalIntro); out.writeBoolean(s.blackArrivalIntroConsumed);
            out.writeLong(s.nextTowerTick);
            out.writeInt(s.towerPositions.size());
            for (long position : s.towerPositions) out.writeLong(position);
        }
        return bytes.toByteArray();
    }

    private static byte[] envelope(byte[] body) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(body);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(body.length + DIGEST_BYTES + 4);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(body.length); out.write(body); out.write(digest);
        }
        return bytes.toByteArray();
    }

    private static Record decodeEnvelope(byte[] envelope) throws Exception {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(envelope))) {
            int length = in.readInt();
            if (length < 32 || length > MAX_ENVELOPE_BYTES || envelope.length != 4 + length + DIGEST_BYTES)
                throw new IOException("Invalid Aegis envelope length");
            byte[] body = in.readNBytes(length);
            byte[] storedDigest = in.readNBytes(DIGEST_BYTES);
            byte[] actualDigest = MessageDigest.getInstance("SHA-256").digest(body);
            if (!MessageDigest.isEqual(storedDigest, actualDigest)) throw new IOException("Aegis SHA-256 mismatch");
            try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(body))) {
                if (data.readInt() != MAGIC || data.readInt() != VERSION) throw new IOException("Aegis magic/version mismatch");
                long sequence = data.readLong();
                UUID actorId = readUuid(data);
                boolean present = data.readBoolean(); boolean defeated = data.readBoolean();
                String dimension = data.readUTF();
                double x = data.readDouble(), y = data.readDouble(), z = data.readDouble();
                double ox = data.readDouble(), oy = data.readDouble(), oz = data.readDouble();
                float yaw = data.readFloat(), pitch = data.readFloat();
                long logicalTick = data.readLong(), runtimeTick = data.readLong(), integrity = data.readLong();
                int defeatTicks = data.readInt(), action = data.readInt(), actionTicks = data.readInt(), introTicks = data.readInt();
                int cooldown = data.readInt(), phase = data.readInt(), terrainCursor = data.readInt(), projectileCursor = data.readInt();
                UUID targetId = readOptionalUuid(data), finalBlow = readOptionalUuid(data);
                boolean blackIntro = data.readBoolean(), introConsumed = data.readBoolean();
                long nextTowerTick = data.readLong();
                int towerCount = data.readInt();
                if (towerCount < 0 || towerCount > MAX_TOWERS) throw new IOException("Invalid tower count");
                List<Long> towers = new ArrayList<>(towerCount);
                for (int i = 0; i < towerCount; i++) towers.add(data.readLong());
                if (data.available() != 0 || sequence < 1L) throw new IOException("Unexpected Aegis payload tail");
                State state = new State(actorId, present, defeated, dimension, x, y, z, ox, oy, oz,
                        yaw, pitch, logicalTick, runtimeTick, integrity, defeatTicks, action, actionTicks,
                        introTicks, cooldown, phase, terrainCursor, projectileCursor, targetId, finalBlow,
                        blackIntro, introConsumed, nextTowerTick, towers);
                return new Record(sequence, state, body, storedDigest);
            }
        }
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits()); out.writeLong(id.getLeastSignificantBits());
    }
    private static UUID readUuid(DataInputStream in) throws IOException { return new UUID(in.readLong(), in.readLong()); }
    private static void writeOptionalUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeBoolean(id != null); if (id != null) writeUuid(out, id);
    }
    private static UUID readOptionalUuid(DataInputStream in) throws IOException { return in.readBoolean() ? readUuid(in) : null; }
    private static String safeMessage(Throwable failure) {
        String value = failure.getMessage();
        if (value == null) return "no detail";
        value = value.replace('\n', ' ').replace('\r', ' ');
        return value.length() > 180 ? value.substring(0, 180) : value;
    }

    public record State(UUID actorId, boolean present, boolean defeated, String dimension,
                        double x, double y, double z, double originX, double originY, double originZ,
                        float yaw, float pitch, long logicalTick, long runtimeTick,
                        long encounterIntegrity, int defeatTicks, int action, int actionTicks, int introTicks,
                        int cooldown, int phase, int terrainCursor, int projectileCursor,
                        UUID targetId, UUID finalBlowPlayer, boolean blackArrivalIntro,
                        boolean blackArrivalIntroConsumed, long nextTowerTick, List<Long> towerPositions) {
        public State {
            if (actorId == null) throw new IllegalArgumentException("actorId required");
            if (dimension == null || dimension.isBlank() || dimension.length() > 256) dimension = "minecraft:overworld";
            x = finite(x); y = finite(y); z = finite(z);
            originX = finite(originX); originY = finite(originY); originZ = finite(originZ);
            yaw = Float.isFinite(yaw) ? yaw : 0.0F; pitch = Float.isFinite(pitch) ? pitch : 0.0F;
            logicalTick = Math.max(0L, logicalTick); runtimeTick = Math.max(0L, runtimeTick);
            encounterIntegrity = Math.max(0L, Math.min(PrincessPresenceSavedData.MAX_ENCOUNTER_INTEGRITY, encounterIntegrity));
            defeatTicks = clamp(defeatTicks, 0, 600); action = clamp(action, 0, 11);
            actionTicks = clamp(actionTicks, 0, 10000); introTicks = clamp(introTicks, 0, 1200);
            cooldown = clamp(cooldown, 0, 12000); phase = clamp(phase, 1, 3);
            terrainCursor = Math.max(0, terrainCursor); projectileCursor = Math.max(0, projectileCursor);
            nextTowerTick = Math.max(0L, nextTowerTick);
            towerPositions = towerPositions == null ? List.of() : List.copyOf(towerPositions.subList(0, Math.min(MAX_TOWERS, towerPositions.size())));
            if (encounterIntegrity == 0L) defeated = true;
        }

        State withRuntimeTick(long value) {
            return new State(actorId, present, defeated, dimension, x, y, z, originX, originY, originZ,
                    yaw, pitch, logicalTick, value, encounterIntegrity, defeatTicks, action, actionTicks,
                    introTicks, cooldown, phase, terrainCursor, projectileCursor, targetId, finalBlowPlayer,
                    blackArrivalIntro, blackArrivalIntroConsumed, nextTowerTick, towerPositions);
        }

        State withPresent(boolean value, SovereignActorRuntime.Snapshot actor) {
            return new State(actorId, value, defeated, actor.dimension(), actor.x(), actor.y(), actor.z(),
                    originX, originY, originZ, actor.yaw(), actor.pitch(), actor.worldTick(), actor.runtimeTick(),
                    encounterIntegrity, defeatTicks, actor.action(), actor.actionTicks(), actor.introTicks(),
                    actor.cooldown(), actor.phase(), actor.terrainCursor(), actor.projectileCursor(), actor.targetId(),
                    finalBlowPlayer, blackArrivalIntro, blackArrivalIntroConsumed, nextTowerTick, towerPositions);
        }

        public SovereignActorRuntime.Snapshot toActorSnapshot() {
            return new SovereignActorRuntime.Snapshot(actorId,
                    present ? SovereignActorRuntime.Presence.PRESENT : SovereignActorRuntime.Presence.SUSPENDED,
                    dimension, x, y, z, yaw, pitch, logicalTick, runtimeTick, action, actionTicks,
                    introTicks, cooldown, phase, terrainCursor, projectileCursor, targetId);
        }
    }

    private record Record(long sequence, State state, byte[] body, byte[] digest) { }

    private static double finite(double value) { return Double.isFinite(value) ? value : 0.0D; }
    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }

    private static final class Store {
        private final Path directory;
        private final Path journal;
        private final Path snapshot;
        private final Path backup;
        private volatile Record latest;
        private volatile boolean corrupt;

        private Store(Path directory) {
            this.directory = directory;
            this.journal = directory.resolve("princess.aegis.journal");
            this.snapshot = directory.resolve("princess.aegis.snapshot");
            this.backup = directory.resolve("princess.aegis.backup");
        }

        private void open() throws IOException { Files.createDirectories(directory); }
        private long lastSequence() { return latest == null ? 0L : latest.sequence; }

        private Loaded loadLatest() {
            if (Files.isRegularFile(journal)) {
                try {
                    long size = Files.size(journal);
                    if (size > MAX_JOURNAL_BYTES) return new Loaded(null, true);
                    byte[] all = Files.readAllBytes(journal);
                    int offset = 0;
                    Record last = null;
                    boolean bad = false;
                    while (offset < all.length) {
                        if (all.length - offset < 4) { bad = true; break; }
                        int length = ByteBuffer.wrap(all, offset, 4).getInt();
                        offset += 4;
                        if (length < 4 + 32 + DIGEST_BYTES || length > MAX_ENVELOPE_BYTES || all.length - offset < length) {
                            bad = true; break;
                        }
                        byte[] envelope = new byte[length];
                        System.arraycopy(all, offset, envelope, 0, length); offset += length;
                        Record record = decodeEnvelope(envelope);
                        if (last != null && record.sequence <= last.sequence) { bad = true; break; }
                        last = record;
                    }
                    latest = last;
                    corrupt = bad;
                    return new Loaded(last, bad);
                } catch (Throwable failure) {
                    corrupt = true;
                    return new Loaded(null, true);
                }
            }
            try {
                Record current = null;
                boolean badSnapshot = false;
                try { current = readSingle(snapshot); }
                catch (Throwable invalidSnapshot) { badSnapshot = true; }
                if (current == null) {
                    try { current = readSingle(backup); }
                    catch (Throwable invalidBackup) { return new Loaded(null, true); }
                }
                latest = current;
                corrupt = badSnapshot;
                return new Loaded(current, badSnapshot);
            } catch (Throwable failure) {
                corrupt = true;
                return new Loaded(null, true);
            }
        }

        private boolean write(Record record, byte[] envelope) {
            Path temporarySnapshot = snapshot.resolveSibling(snapshot.getFileName() + ".tmp");
            boolean journalCommitted = false;
            try {
                ByteBuffer frame = ByteBuffer.allocate(4 + envelope.length).putInt(envelope.length).put(envelope);
                frame.flip();
                if (corrupt || !Files.isRegularFile(journal)) {
                    Path repairedJournal = journal.resolveSibling(journal.getFileName() + ".tmp");
                    Files.write(repairedJournal, frame.array(), StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                    try (FileChannel channel = FileChannel.open(repairedJournal, StandardOpenOption.WRITE)) { channel.force(true); }
                    try { Files.move(repairedJournal, journal, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
                    catch (AtomicMoveNotSupportedException unsupported) { Files.move(repairedJournal, journal, StandardCopyOption.REPLACE_EXISTING); }
                } else {
                    try (FileChannel channel = FileChannel.open(journal, StandardOpenOption.CREATE,
                            StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
                        while (frame.hasRemaining()) channel.write(frame);
                        channel.force(true);
                    }
                }
                // The append-only journal fsync is the durable commit point. The snapshot
                // and backup are repairable accelerators; their failure must not reject a
                // combat transaction that is already committed to the journal.
                journalCommitted = true;
                latest = record;
                corrupt = false;
                if (Files.exists(snapshot)) {
                    try { Files.copy(snapshot, backup, StandardCopyOption.REPLACE_EXISTING); }
                    catch (IOException ignored) { }
                }
                try {
                    Files.write(temporarySnapshot, envelope, StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                    try (FileChannel channel = FileChannel.open(temporarySnapshot, StandardOpenOption.WRITE)) { channel.force(true); }
                    try { Files.move(temporarySnapshot, snapshot, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
                    catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporarySnapshot, snapshot, StandardCopyOption.REPLACE_EXISTING); }
                } catch (Throwable snapshotFailure) {
                    try { Files.deleteIfExists(temporarySnapshot); } catch (IOException ignored) { }
                }
                compactIfNeeded(envelope);
                return true;
            } catch (Throwable failure) {
                try { Files.deleteIfExists(temporarySnapshot); } catch (IOException ignored) { }
                if (journalCommitted) {
                    latest = record;
                    corrupt = false;
                    return true;
                }
                return false;
            }
        }

        private void compactIfNeeded(byte[] latestEnvelope) {
            try {
                if (!Files.isRegularFile(journal) || Files.size(journal) <= MAX_JOURNAL_BYTES) return;
                Path compact = journal.resolveSibling(journal.getFileName() + ".tmp");
                ByteBuffer frame = ByteBuffer.allocate(4 + latestEnvelope.length).putInt(latestEnvelope.length).put(latestEnvelope);
                Files.write(compact, frame.array(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                try (FileChannel channel = FileChannel.open(compact, StandardOpenOption.WRITE)) { channel.force(true); }
                try { Files.move(compact, journal, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
                catch (AtomicMoveNotSupportedException unsupported) { Files.move(compact, journal, StandardCopyOption.REPLACE_EXISTING); }
            } catch (Throwable ignored) { /* Never fail a committed checkpoint because compaction was unavailable. */ }
        }

        private Record readSingle(Path file) throws Exception {
            if (!Files.isRegularFile(file)) return null;
            long length = Files.size(file);
            if (length < 40 || length > MAX_ENVELOPE_BYTES + 4L) throw new IOException("Invalid ledger snapshot size");
            return decodeEnvelope(Files.readAllBytes(file));
        }

        private record Loaded(Record record, boolean corrupt) { }
    }
}
