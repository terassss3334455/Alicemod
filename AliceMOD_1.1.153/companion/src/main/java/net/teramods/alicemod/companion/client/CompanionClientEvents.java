package net.teramods.alicemod.companion.client;

import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.common.MinecraftForge;
import net.teramods.alicemod.companion.network.CompanionGuardianNetwork;
import net.teramods.alicemod.companion.CompanionRuntimeGuard;
import net.teramods.alicemod.companion.AliceModCompanionMod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.UUID;

/** Client-side retry/ack monitor; only the server-side main service can create the Actor. */
public final class CompanionClientEvents {
    private static final Logger LOGGER = LoggerFactory.getLogger("AliceMOD-Companion-Client");
    private static final int ENSURE_RETRY_TICKS = 40;
    private static final int STATUS_POLL_TICKS = 100;
    private static final int MAX_ENSURE_ATTEMPTS = 4;
    private static final int MAX_QUERY_RETRIES = 3;

    private static UUID activeRequest;
    private static int retryTicks;
    private static int ensureAttempts;
    private static int queryRetries;
    private static boolean monitoringRegion;
    private static boolean waitingForReply;
    private static int reentryStopProbeTicks;
    private static boolean reentryMainBridgeUnavailableLogged;
    private static boolean startupTickLogged;
    private static volatile boolean reentryStopWorkerActive;
    private static boolean registered;

    private CompanionClientEvents() { }

    /** Explicit registration avoids relying on optional automatic subscriber discovery. */
    public static void register() {
        if (!CompanionRuntimeGuard.isDirectCaller(AliceModCompanionMod.class.getName())) return;
        if (registered) return;
        MinecraftForge.EVENT_BUS.register(CompanionClientEvents.class);
        registered = true;
        LOGGER.info("[REENTRY_GUARDIAN] always-on client lifecycle monitor registered at Companion startup");
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!startupTickLogged) {
            startupTickLogged = true;
            LOGGER.info("[REENTRY_GUARDIAN] startup monitor heartbeat active; summon request state is independent");
        }
        // This independent Companion path is always active, even when no summon request
        // is pending. It supervises the same-save reentry stop lifecycle from startup.
        monitorReentryStop(minecraft);
        if (activeRequest == null && CompanionKeyMappings.SUMMON_PRINCESS.consumeClick()) {
            beginRequest(minecraft);
        }
        if (activeRequest == null) return;
        if (retryTicks > 0) {
            retryTicks--;
            return;
        }

        if (monitoringRegion) {
            if (!waitingForReply) {
                try {
                    CompanionGuardianNetwork.sendStatusQuery(activeRequest);
                    waitingForReply = true;
                    retryTicks = ENSURE_RETRY_TICKS;
                } catch (Throwable failure) {
                    LOGGER.error("[PRINCESS_GUARDIAN] status probe could not be sent", failure);
                    queryRetries++;
                    retryTicks = ENSURE_RETRY_TICKS;
                    if (queryRetries > MAX_QUERY_RETRIES) finish(minecraft, false,
                            "王女の召喚領域の状態を確認できませんでした。");
                }
            } else {
                queryRetries++;
                if (queryRetries > MAX_QUERY_RETRIES) {
                    waitingForReply = false;
                    queryRetries = 0;
                }
                retryTicks = ENSURE_RETRY_TICKS;
            }
        } else {
            sendEnsure(minecraft);
        }
    }


    /**
     * Independent same-process safety monitor. It asks the main mod only for a validated
     * save-scoped stop target, then runs an independent halt(true) wait worker.
     * It never invokes stopServer/close off-thread and never kills or interrupts a thread.
     */
    private static void monitorReentryStop(Minecraft minecraft) {
        if (minecraft == null || !minecraft.isSameThread()) return;
        if (++reentryStopProbeTicks < 20) return;
        reentryStopProbeTicks = 0;

        if (reentryStopWorkerActive) return;
        try {
            ClassLoader loader = CompanionClientEvents.class.getClassLoader();
            Class<?> client = Class.forName(
                    "net.teramods.alicemod.client.SovereignHardReentryClient", false, loader);
            Method candidateMethod = client.getMethod("companionStopFallbackSaveId");
            Object candidateValue = candidateMethod.invoke(null);
            String saveId = candidateValue instanceof String value ? value : "";
            if (saveId.isBlank()) return;

            Method claimMethod = client.getMethod("companionClaimEmergencyStopTarget", String.class);
            Object serverObject = claimMethod.invoke(null, saveId);
            if (!(serverObject instanceof MinecraftServer server)) return;

            // Run the fallback off the render thread. First enqueue a stop signal through
            // the server's own BlockableEventLoop (which wakes its parked loop), then call
            // halt(true) from this Companion-owned daemon worker. The latter sets the
            // vanilla run flag and joins the server thread while runServer performs its
            // normal stopServer/save sequence. It never calls stopServer off-thread.
            // These are direct compile-time Mojmap calls, not fragile reflection strings.
            reentryStopWorkerActive = true;
            Thread worker = new Thread(() -> {
                try {
                    try {
                        server.execute(() -> server.halt(false));
                        LOGGER.error("[REENTRY_GUARDIAN] Companion queued independent halt signal: save={} route=server-event-loop",
                                saveId);
                    } catch (Throwable queueFailure) {
                        LOGGER.warn("[REENTRY_GUARDIAN] server event-loop enqueue unavailable; using direct halt(true): save={}",
                                saveId, queueFailure);
                    }
                    server.halt(true);
                    LOGGER.error("[REENTRY_GUARDIAN] Companion halt(true) wait completed for exact save={}", saveId);
                } catch (Throwable failure) {
                    LOGGER.error("[REENTRY_GUARDIAN] Companion emergency halt/join failed for exact save={}", saveId, failure);
                } finally {
                    reentryStopWorkerActive = false;
                }
            }, "AliceMOD-Companion-ReentryStop");
            worker.setDaemon(true);
            worker.start();
        } catch (ClassNotFoundException missingMainMod) {
            if (!reentryMainBridgeUnavailableLogged) {
                reentryMainBridgeUnavailableLogged = true;
                LOGGER.debug("[REENTRY_GUARDIAN] main AliceMOD reentry bridge is not present; Companion remains passive");
            }
        } catch (Throwable failure) {
            reentryStopWorkerActive = false;
            LOGGER.error("[REENTRY_GUARDIAN] independent emergency stop monitor failed", failure);
        }
    }

    private static void beginRequest(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) return;
        if (!minecraft.player.isCreative()) {
            minecraft.player.displayClientMessage(
                    Component.translatable("message.alicemod.nameless_creative_only"), true);
            return;
        }
        activeRequest = UUID.randomUUID();
        retryTicks = 0;
        ensureAttempts = 0;
        queryRetries = 0;
        monitoringRegion = false;
        waitingForReply = false;
        sendEnsure(minecraft);
    }

    private static void sendEnsure(Minecraft minecraft) {
        if (activeRequest == null) return;
        if (ensureAttempts >= MAX_ENSURE_ATTEMPTS) {
            finish(minecraft, false, "王女の召喚要求への応答がありませんでした。もう一度Kキーを押してください。");
            return;
        }
        ensureAttempts++;
        waitingForReply = true;
        retryTicks = ENSURE_RETRY_TICKS;
        try {
            CompanionGuardianNetwork.sendEnsure(activeRequest);
            LOGGER.info("[PRINCESS_GUARDIAN] summon ensure packet sent: request={} attempt={}", activeRequest, ensureAttempts);
        } catch (Throwable failure) {
            waitingForReply = false;
            LOGGER.error("[PRINCESS_GUARDIAN] summon ensure packet send failed", failure);
        }
    }

    /** Called only on the client thread by the Companion response packet. */
    public static void acceptResponse(UUID requestId, String status) {
        if (!CompanionRuntimeGuard.hasResponsePermit(requestId)) return;
        if (activeRequest == null || requestId == null || !activeRequest.equals(requestId)) return;
        Minecraft minecraft = Minecraft.getInstance();
        waitingForReply = false;
        String value = status == null ? "RETRY" : status;
        LOGGER.info("[PRINCESS_GUARDIAN] response received: request={} status={}", requestId, value);

        switch (value) {
            case "STARTED", "PREPARING" -> {
                monitoringRegion = true;
                queryRetries = 0;
                retryTicks = STATUS_POLL_TICKS;
                if (minecraft.player != null) minecraft.player.displayClientMessage(
                        Component.translatable("message.alicemod.nameless_region_preparing"), true);
            }
            case "ACTIVE" -> finish(minecraft, true,
                    "王女の召喚と召喚領域の初期構築が完了しました。");
            case "DEFEATED" -> finish(minecraft, false,
                    "王女は撃破済みです。召喚領域の再構築要求は行いません。");
            case "ABSENT", "RETRY", "UNKNOWN" -> {
                monitoringRegion = false;
                retryTicks = 20;
                if (ensureAttempts >= MAX_ENSURE_ATTEMPTS) {
                    finish(minecraft, false,
                            "王女の召喚処理を完了できませんでした。AliceMODとCompanionのログを確認してください。");
                }
            }
            default -> finish(minecraft, false,
                    "王女の召喚要求が拒否されました。クリエイティブモードとサーバーログを確認してください。");
        }
    }

    private static void finish(Minecraft minecraft, boolean success, String message) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.literal(message), true);
        }
        LOGGER.info("[PRINCESS_GUARDIAN] monitor finished: success={} request={}", success, activeRequest);
        activeRequest = null;
        retryTicks = 0;
        ensureAttempts = 0;
        queryRetries = 0;
        monitoringRegion = false;
        waitingForReply = false;
    }
}
