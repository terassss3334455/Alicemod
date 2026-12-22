package net.teramods.alicemod.uecs;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.teramods.alicemod.uecs.model.PresenceKind;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class UecsCommand {
    private UecsCommand() { }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("uecs")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(context -> {
                    context.getSource().sendSuccess(() -> Component.literal(UECS.statusLine()), false);
                    return 1;
                }))
                .then(Commands.literal("history")
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 30))
                                .executes(context -> {
                                    int count = IntegerArgumentType.getInteger(context, "count");
                                    var lines = UECS.historyLines(count);
                                    if (lines.isEmpty()) {
                                        context.getSource().sendSuccess(() -> Component.literal("UECS history is empty."), false);
                                    } else {
                                        for (String line : lines)
                                            context.getSource().sendSuccess(() -> Component.literal(line), false);
                                    }
                                    return lines.size();
                                })))
                .then(Commands.literal("persisted")
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 30))
                                .executes(context -> {
                                    var lines = UECS.persistedHistoryLines(context.getSource().getServer(),
                                            IntegerArgumentType.getInteger(context, "count"));
                                    for (String line : lines) context.getSource().sendSuccess(() -> Component.literal(line), false);
                                    if (lines.isEmpty()) context.getSource().sendSuccess(() -> Component.literal("No persisted UECS journal entries."), false);
                                    return lines.size();
                                })))
                .then(Commands.literal("adapters").executes(context -> {
                    for (String line : UECS.adapterLines()) context.getSource().sendSuccess(() -> Component.literal(line), false);
                    return UECS.adapterLines().size();
                }))
                .then(Commands.literal("capabilities")
                        .then(Commands.argument("kind", StringArgumentType.word()).executes(context -> {
                            String raw = StringArgumentType.getString(context, "kind");
                            PresenceKind kind;
                            try { kind = PresenceKind.valueOf(raw.toUpperCase(java.util.Locale.ROOT)); }
                            catch (IllegalArgumentException invalid) {
                                context.getSource().sendFailure(Component.literal("Unknown kind. Use " + java.util.Arrays.toString(PresenceKind.values())));
                                return 0;
                            }
                            for (String line : UECS.capabilityLines(kind)) context.getSource().sendSuccess(() -> Component.literal(line), false);
                            return UECS.capabilityLines(kind).size();
                        })))
                .then(Commands.literal("matrix").executes(context -> {
                    for (String line : UECS.capabilityMatrixLines())
                        context.getSource().sendSuccess(() -> Component.literal(line), false);
                    return UECS.capabilityMatrixLines().size();
                }))
                .then(Commands.literal("execution").executes(context -> {
                    var lines = UECS.executionLines(30);
                    for (String line : lines) context.getSource().sendSuccess(() -> Component.literal(line), false);
                    if (lines.isEmpty()) context.getSource().sendSuccess(() -> Component.literal("No UECS execution records."), false);
                    return lines.size();
                }))
                .then(Commands.literal("integrity").executes(context -> {
                    var lines = UECS.integrityLines(context.getSource().getServer().getTickCount());
                    for (String line : lines) context.getSource().sendSuccess(() -> Component.literal(line), false);
                    return lines.size();
                }))
                .then(Commands.literal("all").executes(context -> {
                    String result = UECS.collectFullDiagnostics(context.getSource().getServer());
                    context.getSource().sendSuccess(() -> Component.literal(result), false);
                    return result.startsWith("UECS all-in-one") ? 1 : 0;
                }))
                .then(Commands.literal("collect").executes(context -> {
                    String result = UECS.collectFullDiagnostics(context.getSource().getServer());
                    context.getSource().sendSuccess(() -> Component.literal(result), false);
                    return result.startsWith("UECS all-in-one") ? 1 : 0;
                }))
                .then(Commands.literal("policy")
                        .then(Commands.argument("kind", StringArgumentType.word()).executes(context -> {
                            String raw = StringArgumentType.getString(context, "kind");
                            PresenceKind kind;
                            try { kind = PresenceKind.valueOf(raw.toUpperCase(java.util.Locale.ROOT)); }
                            catch (IllegalArgumentException invalid) {
                                context.getSource().sendFailure(Component.literal("Unknown kind. Use " + java.util.Arrays.toString(PresenceKind.values())));
                                return 0;
                            }
                            for (String line : UECS.policyLines(kind)) context.getSource().sendSuccess(() -> Component.literal(line), false);
                            return UECS.policyLines(kind).size();
                        })))
                .then(Commands.literal("scan").executes(context -> {
                    boolean started = UECS.startStaticScan(context.getSource().getServer());
                    context.getSource().sendSuccess(() -> Component.literal(started
                            ? "UECS static JAR inventory started asynchronously; report: config/alicemod/uecs-static-scan.txt"
                            : "UECS static scan is disabled or already running."), false);
                    return started ? 1 : 0;
                })));
    }
}
