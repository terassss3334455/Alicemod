package net.teramods.alicemod.sovereign.aegis;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.command.NamelessPrincessCommand;
import net.teramods.alicemod.sovereign.PrincessPresenceSavedData;
import net.teramods.alicemod.sovereign.actor.SovereignActorRuntime;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Server-thread-only bridge. Registered during Forge mod discovery; it never manipulates foreign mod state. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignAegisForgeHooks {
    private static long lastObservedServerTick = Long.MIN_VALUE;
    private static long lastSummonCommandAuditTick = Long.MIN_VALUE;
    private static boolean startupRecoveryCompleted;

    private SovereignAegisForgeHooks() { }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        MinecraftServer server = event.getServer();
        try {
            Path root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            String worldKey = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(root.toString().getBytes(StandardCharsets.UTF_8))).substring(0, 24);
            Path worldLedger = root.resolve("data").resolve("alicemod_aegis");
            Path externalLedger = FMLPaths.CONFIGDIR.get().resolve("alicemod")
                    .resolve("aegis").resolve("worlds").resolve(worldKey);
            SovereignAegisEngine.serverStarted(server);
            boolean opened = SovereignAegisLedger.open(worldLedger, externalLedger);
            SovereignAegisEngine.ledgerOpened(opened);

            Path actorFile = root.resolve("data").resolve("alicemod_nameless_princess.actor");
            SovereignActorRuntime runtime = SovereignActorRuntime.get();
            if (!runtime.ensureRunningInline(actorFile)) {
                AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] Existing Actor runtime remains unavailable: {}", runtime.lastFailure());
            }
            // ServerAboutToStart fires before ServerLevel instances are guaranteed to exist.
            // Defer SavedData access/reconciliation until the first live server tick.
            startupRecoveryCompleted = false;
            lastObservedServerTick = Long.MIN_VALUE;
            lastSummonCommandAuditTick = Long.MIN_VALUE;
            AliceMOD.LOGGER.info("[SOVEREIGN_AEGIS] world protection activated; SavedData recovery deferred until overworld is available; ledger={}, restartRequired=false",
                    SovereignAegisLedger.status());
        } catch (Throwable failure) {
            SovereignAegisEngine.ledgerOpened(false);
            AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] startup bridge failed; existing Princess authority remains enabled", failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        long tick = server.getTickCount();
        SovereignAegisEngine.serverHeartbeat(tick);
        // The Commands dispatcher is constructed before the first live server tick.
        // Reassert the two summon aliases at startup and at a bounded cadence so an
        // external dispatcher mutation cannot leave the Princess permanently unsummonable.
        if (lastSummonCommandAuditTick == Long.MIN_VALUE || tick - lastSummonCommandAuditTick >= 100L) {
            boolean commandsReady = NamelessPrincessCommand.ensureRegistered(server.getCommands().getDispatcher());
            SovereignAegisEngine.observePrincessCommandRegistration(commandsReady, tick);
            lastSummonCommandAuditTick = tick;
        }
        if (tick == lastObservedServerTick || tick % 5L != 0L) return;
        lastObservedServerTick = tick;
        try {
            SovereignActorRuntime runtime = SovereignActorRuntime.get();
            Path actorFile = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("alicemod_nameless_princess.actor");
            if (!runtime.ensureRunningInline(actorFile)) {
                AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] Actor runtime self-check could not resume: {}", runtime.lastFailure());
            }
            if (server.overworld() == null) {
                // World storage is not ready yet. Retry on the next bounded audit interval.
                return;
            }
            PrincessPresenceSavedData data = PrincessPresenceSavedData.get(server);
            if (!startupRecoveryCompleted) {
                boolean recovered = SovereignAegisEngine.recoverIfUnambiguous(data, runtime);
                startupRecoveryCompleted = true;
                AliceMOD.LOGGER.info("[SOVEREIGN_AEGIS] deferred Princess SavedData recovery completed; changedState={}", recovered);
            }
            SovereignAegisEngine.observe(data, runtime.snapshot(), tick);
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] bounded snapshot audit failed; live Princess authority was not cancelled", failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onServerStopping(ServerStoppingEvent event) {
        SovereignAegisEngine.serverStopped();
        lastSummonCommandAuditTick = Long.MIN_VALUE;
        lastObservedServerTick = Long.MIN_VALUE;
        startupRecoveryCompleted = false;
        try {
            MinecraftServer server = event.getServer();
            PrincessPresenceSavedData data = PrincessPresenceSavedData.get(server);
            SovereignAegisEngine.checkpointShutdown(data, SovereignActorRuntime.get().snapshot());
            SovereignActorRuntime.get().persistNow();
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[SOVEREIGN_AEGIS] final checkpoint failed; existing saved data is retained", failure);
        }
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> command = Commands.literal("alicemod_aegis")
                .executes(context -> {
                    for (String line : SovereignAegisEngine.statusLines()) {
                        context.getSource().sendSuccess(() -> Component.literal(line), false);
                    }
                    return 1;
                });
        event.getDispatcher().register(command);
    }
}
