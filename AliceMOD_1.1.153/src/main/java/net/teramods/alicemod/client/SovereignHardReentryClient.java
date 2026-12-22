package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.core.BlockPos;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.mixin.SovereignMinecraftServerStorageAccessor;
import net.teramods.alicemod.mixin.SovereignConfirmScreenAccessor;
import net.teramods.alicemod.sovereign.SovereignReentryPresentation;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;


/**
 * Rebuilds the entire integrated singleplayer world while keeping a dedicated AliceMOD
 * maintenance screen visible. Internally this still performs the necessary vanilla
 * save/stop/re-open lifecycle; it does not merely respawn the player or retry entity removal.
 */
public final class SovereignHardReentryClient {
    private static final int MAX_WAIT_TICKS = 1800;
    private static final int MAX_PREPARE_WAIT_TICKS = 200;
    /** Keep the presentation until the spawn-area terrain is present and stable. */
    private static final int REQUIRED_TERRAIN_STABLE_TICKS = 40;

    private static String pendingSaveId;
    private static IntegratedServer oldIntegratedServer;
    private static SovereignReentryScreen maintenanceScreen;
    private static SovereignReentryPresentation presentation = SovereignReentryPresentation.GENERIC;
    private static boolean clearIssued;
    private static boolean serverStopRequested;
    private static boolean reopenIssued;
    private static boolean commitRequested;
    private static boolean stopFailureLatched;
    private static long stopRequestedAtMillis;
    private static long lastCompanionStopFallbackAtMillis;
    private static int companionStopFallbackAttempts;
    private static final long COMPANION_STOP_FALLBACK_DELAY_MILLIS = 3_000L;
    private static final long COMPANION_STOP_FALLBACK_RETRY_MILLIS = 5_000L;
    private static final int MAX_COMPANION_STOP_FALLBACK_ATTEMPTS = 2;
    private static int prepareWaitTicks;
    private static int waitTicks;
    private static int terrainReadyTicks;
    private static Screen autoContinuedConfirmScreen;
    private static volatile boolean directVanillaTickDriverActive;

    private SovereignHardReentryClient() { }

    /** Set by the Minecraft.runTick Redirect before vanilla's tick dispatches Forge events. */
    public static void markDirectVanillaTickDriverActive() {
        if (!SovereignActorIngressGate.isAliceModCaller()) return;
        directVanillaTickDriverActive = true;
    }

    /** Allows ClientTickEvent to act as a fallback only when the vanilla hook is absent. */
    public static boolean isDirectVanillaTickDriverActive() {
        return directVanillaTickDriverActive;
    }

    /**
     * Opens the themed screen immediately but keeps the current ClientLevel and
     * IntegratedServer alive until the server explicitly commits the rebuild.
     */
    public static void prepare(String requestedSaveId, int presentationId) {
        Minecraft minecraft = Minecraft.getInstance();
        // This is a local client-lifecycle operation, not a server authority mutation.
        // The packet handler has already enforced PLAY_TO_CLIENT. Revalidate the exact
        // active singleplayer host/save and client thread here instead of walking a
        // Forge networking stack whose implementation frames vary by runtime.
        if (!minecraft.isSameThread() || !isUsableSaveId(requestedSaveId) || minecraft.level == null) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] rejected prepare: no active local world or invalid save id '{}'", requestedSaveId);
            return;
        }
        IntegratedServer integrated = minecraft.getSingleplayerServer();
        if (integrated == null) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] rejected prepare: client is not hosting an integrated world");
            return;
        }
        String actualSaveId = saveId(integrated);
        if (!requestedSaveId.equals(actualSaveId)) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] rejected prepare save mismatch: requested={} actual={}", requestedSaveId, actualSaveId);
            return;
        }

        SovereignReentryPresentation incoming = SovereignReentryPresentation.fromNetworkId(presentationId);
        if (pendingSaveId != null) {
            if (!pendingSaveId.equals(actualSaveId) || oldIntegratedServer != integrated) {
                AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] rejected conflicting prepare while another rebuild is pending: pending={} incoming={}", pendingSaveId, actualSaveId);
                return;
            }
            promotePresentation(minecraft, incoming);
            return;
        }

        pendingSaveId = actualSaveId;
        oldIntegratedServer = integrated;
        presentation = incoming;
        maintenanceScreen = new SovereignReentryScreen(presentation);
        clearIssued = false;
        serverStopRequested = false;
        reopenIssued = false;
        commitRequested = false;
        stopFailureLatched = false;
        stopRequestedAtMillis = 0L;
        lastCompanionStopFallbackAtMillis = 0L;
        companionStopFallbackAttempts = 0;
        prepareWaitTicks = 0;
        waitTicks = 0;
        terrainReadyTicks = 0;
        autoContinuedConfirmScreen = null;
        minecraft.setScreen(maintenanceScreen);
        maintenanceScreen.setStatus(statusFor(
                "世界の再構成開始を待機しています…",
                "王女の消滅処理を試行しました。同じセーブを再構成します…",
                "主権剣の独立記録を確定し、同じセーブを再構成します…"));
        AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] reconstruction screen prepared before world shutdown: save={} presentation={} worldStillActive=true",
                actualSaveId, presentation);
    }

    private static void promotePresentation(Minecraft minecraft, SovereignReentryPresentation incoming) {
        if (incoming == null || incoming.priority() <= presentation.priority() || commitRequested) return;
        presentation = incoming;
        maintenanceScreen = new SovereignReentryScreen(presentation);
        maintenanceScreen.setStatus(statusFor(
                "世界の再構成開始を待機しています…",
                "王女の消滅処理を試行しました。同じセーブを再構成します…",
                "主権剣の独立記録を確定し、同じセーブを再構成します…"));
        if (minecraft != null) minecraft.setScreen(maintenanceScreen);
        AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] prepared screen presentation promoted to {}", presentation);
    }

    /** The second packet commits the actual save/stop/re-open lifecycle. */
    public static void request(String requestedSaveId, int presentationId) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.isSameThread()) return;
        if (pendingSaveId == null) {
            prepare(requestedSaveId, presentationId);
        } else if (!pendingSaveId.equals(requestedSaveId)) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] rejected commit save mismatch: pending={} incoming={}", pendingSaveId, requestedSaveId);
            return;
        } else {
            promotePresentation(minecraft, SovereignReentryPresentation.fromNetworkId(presentationId));
        }
        if (pendingSaveId == null || minecraft.level == null
                || minecraft.getSingleplayerServer() != oldIntegratedServer
                || oldIntegratedServer == null || oldIntegratedServer.isStopped()
                || !requestedSaveId.equals(saveId(oldIntegratedServer))) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] rejected commit: active integrated server/save no longer matches the prepared world");
            return;
        }
        if (commitRequested) {
            AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] duplicate rebuild commit coalesced for save={}", pendingSaveId);
            return;
        }
        commitRequested = true;
        AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] rebuild commit received; beginning world shutdown: save={} presentation={}",
                pendingSaveId, presentation);
        // The packet handler has already enqueued this method on Minecraft's client
        // thread. The state machine first requests vanilla IntegratedServer shutdown;
        // ClientLevel is detached only after the server confirms its own save/stop path.
        tick(minecraft);
    }

    /** Compatibility entry for older in-process callers. */
    public static void request(String requestedSaveId) {
        request(requestedSaveId, SovereignReentryPresentation.GENERIC.networkId());
    }

    /** Runs on the client END tick. */
    public static void tick(Minecraft minecraft) {
        if (pendingSaveId == null || minecraft == null || !minecraft.isSameThread()) return;
        // State can only be created by the guarded prepare packet above. Once created,
        // the tick driver must not re-run an ingress stack walk: Forge/Minecraft frames
        // differ between the Mixin driver and the event fallback.
        if (stopFailureLatched) {
            if (oldIntegratedServer == null || oldIntegratedServer.isStopped()) {
                stopFailureLatched = false;
                waitTicks = 0;
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] server stopped after emergency supervision; continuing same-save reopen: save={}", pendingSaveId);
            } else {
                if (maintenanceScreen != null) maintenanceScreen.setStatus(Component.literal(
                        "旧ワールドの停止応答を待機しています。独立監視経路で終了を再要求しています…"));
                return;
            }
        }
        if (maintenanceScreen != null && minecraft.screen != maintenanceScreen) {
            maintenanceScreen.tick();
        }

        // The server owns the fixed completion flush. This client waits only for its
        // bounded commit packet; it never tries to drain projectile or chained-target work.
        if (!commitRequested) {
            prepareWaitTicks++;
            if (minecraft.level == null || minecraft.getSingleplayerServer() != oldIntegratedServer) {
                fail(minecraft, "再構成待機中にアクティブなワールドが切り替わりました。");
                return;
            }
            if (minecraft.screen != maintenanceScreen) minecraft.setScreen(maintenanceScreen);
            maintenanceScreen.setStatus(statusFor(
                    "世界の再構成開始を待機しています…",
                    "王女の消滅確認を待たず、同じワールドを再構成します…",
                    "主権剣の独立記録を確定しています…"));
            if (prepareWaitTicks % 100 == 0) {
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] themed screen awaits bounded server commit: save={} presentation={} waitTicks={}",
                        pendingSaveId, presentation, prepareWaitTicks);
            }
            if (prepareWaitTicks >= MAX_PREPARE_WAIT_TICKS) {
                fail(minecraft, "サーバーから再構成開始の確定通知が届きませんでした。旧ワールドは維持されています。");
            }
            return;
        }

        // Do not replace vanilla's transient connection / terrain screens. WorldOpenFlows
        // uses their lifecycle while the integrated server and ClientLevel are created.
        // The themed presentation is drawn above them through ScreenEvent.Render.Post.
        if (minecraft.screen != null && minecraft.screen.getClass().getName().endsWith("DatapackLoadFailureScreen")) {
            fail(minecraft, "世界データパックの読み込みに失敗しました。セーブ設定とログを確認してください。");
            return;
        }

        if (!clearIssued) {
            IntegratedServer active = minecraft.getSingleplayerServer();
            if (oldIntegratedServer == null || !pendingSaveId.equals(saveId(oldIntegratedServer))
                    || (active != null && active != oldIntegratedServer)) {
                fail(minecraft, "再構築停止待機中に統合サーバーまたはセーブの識別情報が変化しました。");
                return;
            }

            // Important ordering: the prior implementation entered clearLevel() first.
            // That synchronous client disconnect path could wait on the still-running
            // integrated server before control returned to issue halt(false). The
            // Companion watchdog was also gated on clearIssued, so it could not rescue
            // this exact deadlock. Signal the exact server first and keep the render
            // thread/maintenance screen alive while vanilla performs stopServer/save.
            if (!serverStopRequested) {
                maintenanceScreen.setStatus(statusFor("旧ワールドサーバーへ安全な停止要求を送っています…",
                        "王女の権能が既存世界の終了を確定しています…",
                        "主権剣の断絶処理を確定しています…"));
                requestIntegratedServerStopOnce();
                if (!serverStopRequested) return;
                waitTicks = 0;
                return;
            }

            if (!oldIntegratedServer.isStopped()) {
                waitTicks++;
                if (waitTicks % 100 == 0) {
                    maintenanceScreen.setStatus(Component.literal(
                            "旧ワールドサーバーの安全な終了処理を待機しています… Companion独立監視も有効です。"));
                    AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] waiting for vanilla integrated-server stop/save before clearing ClientLevel: save={} waitTicks={} running={} companionFallbackAttempts={}",
                            pendingSaveId, waitTicks, oldIntegratedServer.isRunning(), companionStopFallbackAttempts);
                }
                if (waitTicks >= MAX_WAIT_TICKS) {
                    stopFailureLatched = true;
                    maintenanceScreen.setStatus(Component.literal(
                            "旧ワールドサーバーの終了が遅延しています。セーブを保護したままCompanion独立停止監視を継続しています…"));
                    AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] stop wait exceeded before ClientLevel clear; retaining exact server/save identity for Companion supervision: save={} running={}",
                            pendingSaveId, oldIntegratedServer.isRunning());
                }
                return;
            }

            // The integrated server has completed its own vanilla shutdown path. Only
            // now detach the client world; this avoids waiting on a live Server thread
            // from inside Minecraft.clearLevel(Screen).
            maintenanceScreen.setStatus(statusFor("旧ワールドの安全な保存と停止を確認しました…",
                    "王女の権能で既存世界を解放しています…",
                    "主権剣の断絶領域を閉じています…"));
            try {
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] old integrated server stopped; now clearing current client world: save={}", pendingSaveId);
                if (minecraft.level != null) {
                    minecraft.clearLevel(maintenanceScreen);
                } else if (minecraft.screen != maintenanceScreen) {
                    minecraft.setScreen(maintenanceScreen);
                }
                clearIssued = true;
                waitTicks = 0;
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] client world clear completed after server stop: save={} levelPresent={}",
                        pendingSaveId, minecraft.level != null);
            } catch (Throwable failure) {
                AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] client world clear failed after integrated server stop", failure);
                fail(minecraft, "保存済みワールドのクライアント切り離しに失敗しました。");
            }
            return;
        }

        if (!reopenIssued) {
            waitTicks++;
            IntegratedServer active = minecraft.getSingleplayerServer();
            boolean oldStopped = oldIntegratedServer == null || oldIntegratedServer.isStopped();
            boolean noClientWorld = minecraft.level == null;
            boolean noRunningServer = active == null || (active == oldIntegratedServer && active.isStopped());
            if (!oldStopped || !noClientWorld || !noRunningServer) {
                if (waitTicks > MAX_WAIT_TICKS) {
                    if (oldIntegratedServer != null && !oldIntegratedServer.isStopped()) {
                        stopFailureLatched = true;
                        if (!serverStopRequested) requestIntegratedServerStopOnce();
                        if (maintenanceScreen != null) maintenanceScreen.setStatus(Component.literal(
                                "旧ワールドサーバーの停止が遅延しています。Companionの独立停止監視を継続しています…"));
                        AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] stop wait exceeded; retaining exact server/save identity for Companion emergency supervision: save={} running={}",
                                pendingSaveId, oldIntegratedServer.isRunning());
                    } else {
                        fail(minecraft, "旧ワールドサーバーの停止を確認できませんでした。");
                    }
                }
                return;
            }

            String saveId = pendingSaveId;
            maintenanceScreen.setStatus(statusFor("同一セーブの世界構造を再生成しています…",
                    "王女の権能で新たな世界構造を再定義しています…",
                    "断絶後の世界管理構造を再構築しています…"));
            reopenIssued = true;
            waitTicks = 0;
            try {
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] old integrated server fully stopped; reopening same save: save={}", saveId);
                minecraft.createWorldOpenFlows().loadLevel(maintenanceScreen, saveId);
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] same-save open requested; awaiting fresh IntegratedServer and ClientLevel: save={}", saveId);
            } catch (Throwable failure) {
                AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] failed to reopen same save: {}", saveId, failure);
                fail(minecraft, "同じセーブの再読み込みに失敗しました。");
            }
            return;
        }

        if (autoContinueSameSaveForgeConfirmation(minecraft)) return;

        waitTicks++;
        if (waitTicks % 100 == 0) {
            IntegratedServer current = minecraft.getSingleplayerServer();
            AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] reconnect watchdog: waitTicks={} newServer={} clientLevel={} player={} screen={} save={}",
                    waitTicks, current != null && current != oldIntegratedServer,
                    minecraft.level != null, minecraft.player != null,
                    minecraft.screen == null ? "<null>" : minecraft.screen.getClass().getSimpleName(), pendingSaveId);
        }

        if (!isFullyReconnected(minecraft)) {
            terrainReadyTicks = 0;
            maintenanceScreen.setStatus(statusFor("新しい世界との接続を確立しています…",
                    "王女の世界構成と接続を同期しています…",
                    "再構成された世界への接続を確立しています…"));
        } else if (!hasSpawnTerrain(minecraft)) {
            terrainReadyTicks = 0;
            maintenanceScreen.setStatus(statusFor("周辺チャンクと地形データを読み込んでいます…",
                    "王女の世界地形を展開しています…",
                    "断絶領域の地形データを再展開しています…"));
        } else {
            terrainReadyTicks++;
            maintenanceScreen.setStatus(statusFor("地形と接続状態を安定確認しています…",
                    "王女の世界構造を安定化しています…",
                    "世界の再構成状態を最終同期しています…"));
        }
        if (waitTicks >= MAX_WAIT_TICKS) {
            String stage = minecraft.getSingleplayerServer() == null
                    ? "新しい統合サーバーが起動しませんでした。"
                    : minecraft.level == null || minecraft.player == null
                        ? "新しいワールド／プレイヤーの接続が完了しませんでした。"
                        : "スポーン地点の地形読み込みが完了しませんでした。";
            fail(minecraft, stage + " 再構成を停止しました。ログを確認してください。");
        }
    }

    /**
     * Auto-accepts only Forge's experimental-world backup confirmation while this exact
     * AliceMOD same-save reconstruction is waiting for WorldOpenFlows. Other confirmation
     * screens, including ordinary world warnings, are never accepted automatically.
     */
    private static boolean autoContinueSameSaveForgeConfirmation(Minecraft minecraft) {
        if (minecraft == null || pendingSaveId == null || !commitRequested
                || !clearIssued || !reopenIssued || minecraft.level != null
                || !(minecraft.screen instanceof ConfirmScreen confirm)
                || autoContinuedConfirmScreen == confirm) return false;

        boolean oldServerStopped = oldIntegratedServer == null || oldIntegratedServer.isStopped();
        IntegratedServer activeServer = minecraft.getSingleplayerServer();
        boolean noActiveWorldServer = activeServer == null
                || (activeServer == oldIntegratedServer && activeServer.isStopped());
        if (!oldServerStopped || !noActiveWorldServer) return false;

        try {
            if (!(confirm.getTitle().getContents() instanceof TranslatableContents titleContents)
                    || !"selectWorld.backupQuestion.experimental".equals(titleContents.getKey())) return false;

            SovereignConfirmScreenAccessor accessor = (SovereignConfirmScreenAccessor)(Object) confirm;
            Component message = accessor.alicemod$getMessage();
            Component affirmative = accessor.alicemod$getYesButton();
            if (message == null || affirmative == null
                    || !(message.getContents() instanceof TranslatableContents messageContents)
                    || !"selectWorld.backupWarning.experimental".equals(messageContents.getKey())) return false;
            if (!(affirmative.getContents() instanceof TranslatableContents affirmativeContents)
                    || !"gui.proceed".equals(affirmativeContents.getKey())) return false;

            String affirmativeText = affirmative.getString();
            for (GuiEventListener child : confirm.children()) {
                if (!(child instanceof AbstractButton button) || !button.active
                        || !affirmativeText.equals(button.getMessage().getString())) continue;
                // Set the latch before invoking the callback because it changes the current screen.
                autoContinuedConfirmScreen = confirm;
                AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] auto-continuing exact Forge experimental-world confirmation for same-save reconstruction: save={}",
                        pendingSaveId);
                button.onPress();
                return true;
            }
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] scoped Forge confirmation auto-continue failed; leaving the screen for manual input: save={}",
                    pendingSaveId, failure);
        }
        return false;
    }

    /**
     * Draw the AliceMOD reconstruction UI above whichever vanilla screen is currently
     * driving WorldOpenFlows. Replacing/cancelling these screens breaks the load handshake.
     */
    public static void renderOverlay(net.minecraft.client.gui.screens.Screen renderedScreen,
                                     net.minecraft.client.gui.GuiGraphics graphics,
                                     int mouseX, int mouseY, float partialTick) {
        if (maintenanceScreen == null || renderedScreen == maintenanceScreen || graphics == null) return;
        if (pendingSaveId == null && !maintenanceScreen.isFailed()) return;
        maintenanceScreen.render(graphics, mouseX, mouseY, partialTick);
    }

    /** Completes only after a new session and the initial spawn terrain are stable. */
    public static void onWorldAvailable(Minecraft minecraft) {
        if (pendingSaveId == null || !reopenIssued || minecraft == null || !minecraft.isSameThread()
                || minecraft.level == null || minecraft.player == null
                || minecraft.getSingleplayerServer() == null) return;

        String reopenedSaveId = saveId(minecraft.getSingleplayerServer());
        if (!pendingSaveId.equals(reopenedSaveId)) {
            fail(minecraft, "別のセーブが開かれました。自動完了を中止しました。");
            return;
        }
        if (minecraft.getSingleplayerServer() == oldIntegratedServer) return;
        if (!isFullyReconnected(minecraft) || !hasSpawnTerrain(minecraft)
                || terrainReadyTicks < REQUIRED_TERRAIN_STABLE_TICKS) return;

        AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] same-save session and spawn terrain stable: save={} newServer=true newClientLevel=true stableTerrainTicks={}",
                pendingSaveId, terrainReadyTicks);
        clear(minecraft);
    }

    /** Requires the player's surrounding 3x3 chunk area to be fully present client-side. */
    private static boolean hasSpawnTerrain(Minecraft minecraft) {
        if (minecraft == null || minecraft.level == null || minecraft.player == null) return false;
        BlockPos playerPos = minecraft.player.blockPosition();
        int centerChunkX = playerPos.getX() >> 4;
        int centerChunkZ = playerPos.getZ() >> 4;
        int y = playerPos.getY();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos probe = new BlockPos((centerChunkX + dx) * 16 + 8, y,
                        (centerChunkZ + dz) * 16 + 8);
                if (!minecraft.level.hasChunkAt(probe)) return false;
            }
        }
        return true;
    }

    private static void requestIntegratedServerStopOnce() {
        if (serverStopRequested || oldIntegratedServer == null || pendingSaveId == null) return;
        if (!pendingSaveId.equals(saveId(oldIntegratedServer))) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] refused explicit halt: integrated save identity changed");
            return;
        }
        if (oldIntegratedServer.isStopped()) {
            serverStopRequested = true;
            stopRequestedAtMillis = System.currentTimeMillis();
            AliceMOD.LOGGER.info("[SOVEREIGN_HARD_REENTRY] integrated server had already entered stopped state");
            return;
        }
        if (oldIntegratedServer.isSameThread()) {
            // Client-side driver must never synchronously wait for or mutate the server thread.
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] refused halt request from the integrated server thread");
            return;
        }
        serverStopRequested = true;
        stopRequestedAtMillis = System.currentTimeMillis();
        lastCompanionStopFallbackAtMillis = 0L;
        companionStopFallbackAttempts = 0;
        try {
            // Wake the vanilla IntegratedServer loop by enqueueing its stop signal on
            // the server-owned BlockableEventLoop. Calling halt(false) directly from
            // the render thread only flips the run flag and may leave a parked server
            // thread asleep until its next scheduled wake-up. The queued task executes
            // on the server thread, where runServer can leave its loop and perform the
            // normal stopServer/player/world save sequence (including EntityStorage).
            oldIntegratedServer.execute(() -> oldIntegratedServer.halt(false));
            AliceMOD.LOGGER.warn("[SOVEREIGN_HARD_REENTRY] primary IntegratedServer halt(false) queued on exact server event loop: save={} running={} companionFallback=armed",
                    pendingSaveId, oldIntegratedServer.isRunning());
        } catch (Throwable failure) {
            // Retain the request identity and timeout so the separately loaded Companion
            // module can perform its own guarded halt(false) attempt.
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] primary integrated-server halt failed; Companion fallback remains armed: save={}",
                    pendingSaveId, failure);
        }
    }

    /**
     * Read-only candidate probe called by the separately loaded Companion Forge MOD.
     * The Companion is polled on the client thread and cannot obtain a server reference
     * unless this exact reconstruction session is still waiting on the exact same save.
     */
    public static String companionStopFallbackSaveId() {
        if (!SovereignActorIngressGate.isRegisteredCompanionCaller(
                "net.teramods.alicemod.companion.client.CompanionClientEvents")) return "";
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null || !minecraft.isSameThread() || pendingSaveId == null
                    || oldIntegratedServer == null || !commitRequested
                    || !serverStopRequested || stopRequestedAtMillis <= 0L) return "";
            long now = System.currentTimeMillis();
            if (now - stopRequestedAtMillis < COMPANION_STOP_FALLBACK_DELAY_MILLIS) return "";
            // Also supervise the interval where running=false but the server thread has
            // not yet completed its vanilla stopServer/save sequence.
            if (oldIntegratedServer.isStopped()) return "";
            if (!pendingSaveId.equals(saveId(oldIntegratedServer))) return "";
            if (companionStopFallbackAttempts >= MAX_COMPANION_STOP_FALLBACK_ATTEMPTS) return "";
            if (companionStopFallbackAttempts > 0
                    && now - lastCompanionStopFallbackAtMillis < COMPANION_STOP_FALLBACK_RETRY_MILLIS) return "";
            return pendingSaveId;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] Companion stop candidate probe failed", failure);
            return "";
        }
    }

    /**
     * Atomically claims the exact integrated server for a Companion-owned emergency halt.
     * This method never saves, closes, interrupts, or mutates the server from the client thread.
     */
    public static Object companionClaimEmergencyStopTarget(String expectedSaveId) {
        if (!SovereignActorIngressGate.isRegisteredCompanionCaller(
                "net.teramods.alicemod.companion.client.CompanionClientEvents")) return null;
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null || !minecraft.isSameThread() || expectedSaveId == null
                    || pendingSaveId == null || !pendingSaveId.equals(expectedSaveId)
                    || oldIntegratedServer == null || !commitRequested
                    || !serverStopRequested || stopRequestedAtMillis <= 0L
                    || oldIntegratedServer.isSameThread() || oldIntegratedServer.isStopped()
                    || !pendingSaveId.equals(saveId(oldIntegratedServer))) return null;
            long now = System.currentTimeMillis();
            if (now - stopRequestedAtMillis < COMPANION_STOP_FALLBACK_DELAY_MILLIS
                    || companionStopFallbackAttempts >= MAX_COMPANION_STOP_FALLBACK_ATTEMPTS
                    || (companionStopFallbackAttempts > 0
                    && now - lastCompanionStopFallbackAtMillis < COMPANION_STOP_FALLBACK_RETRY_MILLIS)) return null;
            companionStopFallbackAttempts++;
            lastCompanionStopFallbackAtMillis = now;
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] Companion claimed independent emergency halt attempt {} for exact save={}",
                    companionStopFallbackAttempts, expectedSaveId);
            return oldIntegratedServer;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] Companion emergency stop claim failed", failure);
            return null;
        }
    }

    private static void fail(Minecraft minecraft, String message) {
        AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] {} save={} clearIssued={} reopenIssued={} levelPresent={} serverPresent={}",
                message, pendingSaveId, clearIssued, reopenIssued,
                minecraft != null && minecraft.level != null,
                minecraft != null && minecraft.getSingleplayerServer() != null);
        if (serverStopRequested && oldIntegratedServer != null && !oldIntegratedServer.isStopped()) {
            // Keep the server identity alive for Companion's independent fallback. The
            // maintenance screen remains visible; once runServer completes stopServer,
            // this state machine can continue/recover instead of losing the stop target.
            stopFailureLatched = true;
            if (!serverStopRequested) requestIntegratedServerStopOnce();
            if (maintenanceScreen != null) maintenanceScreen.setStatus(Component.literal(
                    message + " Companionの独立停止監視を継続しています…"));
            return;
        }
        if (maintenanceScreen != null) maintenanceScreen.setFailed(Component.literal(message + " ログを確認してください。"));
        if (minecraft != null && maintenanceScreen != null && minecraft.screen != maintenanceScreen)
            minecraft.setScreen(maintenanceScreen);
        // Leave the maintenance screen visible rather than silently returning to a menu.
        resetReentryState();
    }

    private static void resetReentryState() {
        pendingSaveId = null;
        oldIntegratedServer = null;
        clearIssued = false;
        serverStopRequested = false;
        reopenIssued = false;
        commitRequested = false;
        stopFailureLatched = false;
        stopRequestedAtMillis = 0L;
        lastCompanionStopFallbackAtMillis = 0L;
        companionStopFallbackAttempts = 0;
        prepareWaitTicks = 0;
        waitTicks = 0;
        terrainReadyTicks = 0;
        autoContinuedConfirmScreen = null;
    }

    private static String saveId(IntegratedServer server) {
        if (server == null) return "";
        try {
            if (!(server instanceof SovereignMinecraftServerStorageAccessor accessor)) return "";
            var storage = accessor.alicemod$getStorageSource();
            String id = storage == null ? "" : storage.getLevelId();
            return isUsableSaveId(id) ? id : "";
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_HARD_REENTRY] could not resolve integrated save session id", failure);
            return "";
        }
    }

    private static boolean isFullyReconnected(Minecraft minecraft) {
        if (minecraft == null || pendingSaveId == null || !reopenIssued
                || minecraft.level == null || minecraft.player == null) return false;
        IntegratedServer current = minecraft.getSingleplayerServer();
        return current != null && current != oldIntegratedServer
                && pendingSaveId.equals(saveId(current));
    }

    private static boolean isUsableSaveId(String saveId) {
        return saveId != null && !saveId.isBlank()
                && !".".equals(saveId) && !"..".equals(saveId)
                && saveId.indexOf('/') < 0 && saveId.indexOf('\\') < 0;
    }

    private static Component statusFor(String generic, String princess, String blade) {
        return Component.literal(switch (presentation) {
            case PRINCESS -> princess;
            case SOVEREIGN_BLADE -> blade;
            default -> generic;
        });
    }

    private static void clear(Minecraft minecraft) {
        // Release the screen pin before intentionally dismissing the screen. This is the
        // only successful-path dismissal point: a fresh same-save session and stable spawn
        // terrain have already been verified.
        maintenanceScreen = null;
        presentation = SovereignReentryPresentation.GENERIC;
        resetReentryState();
        if (minecraft != null) minecraft.setScreen(null);
    }
}
