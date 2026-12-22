package net.teramods.alicemod.command;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import net.teramods.alicemod.sovereign.NamelessPrincessSummonService;

/** Command fallback for the creative-only dedicated key/channel. No item, recipe, egg or natural spawn exists. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NamelessPrincessCommand {
    private NamelessPrincessCommand() { }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        ensureRegistered(event.getDispatcher());
    }

    /**
     * Direct dispatcher registration used by the Commands-constructor Mixin.
     * It is deliberately independent from RegisterCommandsEvent because some
     * hostile loader plugins remove third-party Forge EventBus subscriptions.
     */
    public static void registerFallback(CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
        ensureRegistered(dispatcher);
    }

    /**
     * Idempotently reasserts both supported command aliases. Brigadier merges nodes
     * with the same literal, so this also repairs a missing command executor without
     * replacing unrelated /alicemod subcommands.
     */
    public static boolean ensureRegistered(CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
        if (dispatcher == null) return false;
        try {
            dispatcher.register(Commands.literal("namelessprincess")
                    .executes(context -> summon(context.getSource().getPlayerOrException()))
                    .then(Commands.literal("archive").requires(source -> source.hasPermission(2))
                            .executes(context -> archive(context.getSource().getPlayerOrException()))));
            dispatcher.register(Commands.literal("alicemod").then(Commands.literal("nameless_princess")
                    .executes(context -> summon(context.getSource().getPlayerOrException()))));
            var root = dispatcher.getRoot();
            var alicemod = root.getChild("alicemod");
            return root.getChild("namelessprincess") != null
                    && alicemod != null && alicemod.getChild("nameless_princess") != null;
        } catch (Throwable failure) {
            AliceMOD.LOGGER.error("[PRINCESS_SUMMON] could not install summon command aliases", failure);
            return false;
        }
    }

    private static int summon(ServerPlayer player) {
        // The command remains a supported fallback. The same AliceMOD-owned service
        // is also exposed through a private packet/key path that does not use Brigadier.
        return NamelessPrincessSummonService.request(player) ? 1 : 0;
    }

    private static int archive(ServerPlayer player) {
        if (!player.isCreative() || !player.hasPermissions(2)) return 0;
        boolean archived = NamelessPrincessAuthority.archive(player.serverLevel());
        player.sendSystemMessage(Component.translatable(archived
                ? "message.alicemod.nameless_archived" : "message.alicemod.nameless_not_present"));
        return archived ? 1 : 0;
    }
}
