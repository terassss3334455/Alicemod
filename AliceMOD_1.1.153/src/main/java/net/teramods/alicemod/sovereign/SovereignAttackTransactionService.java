package net.teramods.alicemod.sovereign;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.sovereign.SovereignAttackTransactionStateMachine.State;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;
import net.teramods.alicemod.uecs.persistence.UecsJournalSavedData;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Transaction ledger for one exact server-side target and one AliceMOD attack request.
 * It records intent and verified outcomes; it never replays an attack after a crash.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignAttackTransactionService {
    private static final int MAX_ACTIVE = 4096;
    private static final Map<UUID, Transaction> ACTIVE = new ConcurrentHashMap<>();
    private static final AtomicLong CREATED = new AtomicLong();
    private static final AtomicLong VERIFIED = new AtomicLong();
    private static final AtomicLong FAILED = new AtomicLong();
    private static final AtomicLong RECOVERY_TRANSITIONS = new AtomicLong();
    private static volatile int startupRecoveryCandidates;

    private static final class Transaction {
        final UUID id;
        final UUID targetId;
        final UUID actorId;
        final String targetType;
        final String dimension;
        final String operation;
        final long startedAt;
        final WeakReference<ServerLevel> level;
        volatile State state = State.CREATED;

        Transaction(UUID id, ServerLevel level, Entity target, Entity actor, String operation) {
            this.id = id;
            this.targetId = target.getUUID();
            this.actorId = actor == null ? null : actor.getUUID();
            this.targetType = safe(target.getType().toString(), 128);
            this.dimension = safe(level.dimension().location().toString(), 128);
            this.operation = safe(operation, 96);
            this.startedAt = level.getGameTime();
            this.level = new WeakReference<>(level);
        }
    }

    private SovereignAttackTransactionService() { }

    public static UUID begin(ServerLevel level, Entity target, Entity actor, String operation) {
        if (SovereignActorIngressGate.shouldBlock("attack-transactions", "begin")) return null;
        if (level == null || target == null || level.getServer() == null
                || !level.getServer().isSameThread() || target.level() != level
                || ACTIVE.size() >= MAX_ACTIVE) return null;
        UUID id = UUID.randomUUID();
        Transaction transaction = new Transaction(id, level, target, actor, operation == null ? "unknown" : operation);
        if (ACTIVE.putIfAbsent(id, transaction) != null) return null;
        CREATED.incrementAndGet();
        persist(transaction, "created");
        return id;
    }

    public static boolean transition(ServerLevel level, UUID attackId, State next, String detail) {
        if (SovereignActorIngressGate.shouldBlock("attack-transactions", "transition")) return false;
        if (attackId == null || next == null) return false;
        Transaction transaction = ACTIVE.get(attackId);
        if (transaction == null) return false;
        ServerLevel owner = level == null ? transaction.level.get() : level;
        if (owner == null || owner.getServer() == null || !owner.getServer().isSameThread()) return false;
        synchronized (transaction) {
            if (!SovereignAttackTransactionStateMachine.canTransition(transaction.state, next)) return false;
            transaction.state = next;
            persist(transaction, detail);
            if (next == State.VERIFIED) {
                VERIFIED.incrementAndGet();
                ACTIVE.remove(attackId, transaction);
            } else if (next == State.FAILED) {
                FAILED.incrementAndGet();
                ACTIVE.remove(attackId, transaction);
            } else if (next == State.RECOVERY_PENDING) {
                RECOVERY_TRANSITIONS.incrementAndGet();
            }
            return true;
        }
    }

    public static State state(UUID attackId) {
        if (SovereignActorIngressGate.shouldBlock("attack-transactions", "state")) return null;
        Transaction transaction = attackId == null ? null : ACTIVE.get(attackId);
        return transaction == null ? null : transaction.state;
    }

    public static int activeCount() {
        return SovereignActorIngressGate.shouldBlock("attack-transactions", "activeCount") ? 0 : ACTIVE.size();
    }

    public static String statusLine() {
        if (SovereignActorIngressGate.shouldBlock("attack-transactions", "statusLine")) return "Attack transactions: access=denied";
        long recoveryPending = ACTIVE.values().stream().filter(transaction -> transaction.state == State.RECOVERY_PENDING).count();
        return "Attack transactions: active=" + ACTIVE.size() + " | created=" + CREATED.get()
                + " | verified=" + VERIFIED.get() + " | failed=" + FAILED.get()
                + " | recoveryPending=" + recoveryPending + " | recoveryTransitions=" + RECOVERY_TRANSITIONS.get()
                + " | priorSessionUnfinished=" + startupRecoveryCandidates;
    }

    private static void persist(Transaction transaction, String detail) {
        ServerLevel level = transaction.level.get();
        if (level == null || level.getServer() == null) return;
        try {
            UecsJournalSavedData data = UecsJournalSavedData.get(level.getServer());
            if (data == null) return;
            String line = transaction.id + "|" + transaction.state.name() + "|" + level.getGameTime()
                    + "|" + transaction.targetId + "|" + (transaction.actorId == null ? "-" : transaction.actorId)
                    + "|" + transaction.dimension + "|" + transaction.targetType + "|" + transaction.operation
                    + "|" + safe(detail, 256);
            data.recordActiveTransaction(transaction.id, line,
                    SovereignAttackTransactionStateMachine.isTerminal(transaction.state));
            data.appendTransaction(line);
        } catch (Throwable ignored) {
            // The attack path remains authoritative; journal failure cannot block gameplay.
        }
    }

    private static String safe(String value, int max) {
        if (value == null) return "unknown";
        String normalized = value.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
        return normalized.length() > max ? normalized.substring(0, max) : normalized;
    }


    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        if (SovereignActorIngressGate.shouldBlock("attack-transactions", "onServerStarted")) return;
        if (event == null || event.getServer() == null) return;
        try {
            UecsJournalSavedData data = UecsJournalSavedData.get(event.getServer());
            if (data == null) { startupRecoveryCandidates = 0; return; }
            Map<String, String> latest = new java.util.LinkedHashMap<>();
            for (String line : data.activeTransactionEntries()) {
                if (line == null) continue;
                String[] fields = line.split("\\|", 3);
                if (fields.length >= 2) latest.put(fields[0], fields[1]);
            }
            int unresolved = 0;
            for (String stateName : latest.values()) {
                try {
                    State state = State.valueOf(stateName);
                    if (!SovereignAttackTransactionStateMachine.isTerminal(state)) unresolved++;
                } catch (IllegalArgumentException ignored) { }
            }
            startupRecoveryCandidates = unresolved;
        } catch (Throwable ignored) {
            startupRecoveryCandidates = -1;
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (SovereignActorIngressGate.shouldBlock("attack-transactions", "onServerStopped")) return;
        if (event == null || event.getServer() == null) return;
        MinecraftServer server = event.getServer();
        for (Map.Entry<UUID, Transaction> entry : ACTIVE.entrySet()) {
            ServerLevel level = entry.getValue().level.get();
            if (level == null || level.getServer() == server) ACTIVE.remove(entry.getKey(), entry.getValue());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        if (SovereignActorIngressGate.shouldBlock("attack-transactions", "onServerStopping")) return;
        if (event == null || event.getServer() == null) return;
        MinecraftServer server = event.getServer();
        for (Transaction transaction : ACTIVE.values()) {
            ServerLevel level = transaction.level.get();
            if (level == null || level.getServer() != server) continue;
            transition(level, transaction.id, State.RECOVERY_PENDING, "server-stopping-before-verification");
        }
    }
}
