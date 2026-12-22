package net.teramods.alicemod.command;

import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.runtime.AliceRuntime;
import net.teramods.alicemod.sovereign.SovereignCrossModDiagnostics;

@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class CrossModDebugCommand {
    private CrossModDebugCommand() { }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("alicemod")
                .then(Commands.literal("crossmod_debug").requires(source -> source.hasPermission(2))
                        .then(Commands.literal("on").executes(ctx -> {
                            SovereignCrossModDiagnostics.setEnabled(true);
                            ctx.getSource().sendSuccess(() -> Component.literal("AliceMOD cross-mod diagnostics: ON"), true);
                            return 1;
                        }))
                        .then(Commands.literal("off").executes(ctx -> {
                            SovereignCrossModDiagnostics.setEnabled(false);
                            ctx.getSource().sendSuccess(() -> Component.literal("AliceMOD cross-mod diagnostics: OFF"), true);
                            return 1;
                        }))
                        .then(Commands.literal("status").executes(ctx -> {
                            boolean on = SovereignCrossModDiagnostics.isEnabled();
                            ctx.getSource().sendSuccess(() -> Component.literal("Cross-mod diagnostics=" + on
                                    + " | logs/alicemod-crossmod-debug.log"), false);
                            return on ? 1 : 0;
                        }))
                        .then(Commands.literal("snapshot").executes(ctx -> {
                            SovereignCrossModDiagnostics.snapshotRuntime();
                            ctx.getSource().sendSuccess(() -> Component.literal("Cross-mod runtime class inventory written to logs/alicemod-crossmod-debug.log"), true);
                            return 1;
                        }))
                        .then(Commands.literal("clear").executes(ctx -> {
                            SovereignCrossModDiagnostics.clearLog();
                            ctx.getSource().sendSuccess(() -> Component.literal("Cross-mod debug log cleared."), true);
                            return 1;
                        })))
                .then(Commands.literal("runtime").requires(source -> source.hasPermission(2))
                        .then(Commands.literal("status").executes(ctx -> sendRuntimeStatus(ctx))))
                .then(Commands.literal("runtime_status").requires(source -> source.hasPermission(2))
                        .executes(CrossModDebugCommand::sendRuntimeStatus)));
    }
    private static int sendRuntimeStatus(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> context) {
        for (String line : AliceRuntime.getDetailedStatusLines()) {
            context.getSource().sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }
}
