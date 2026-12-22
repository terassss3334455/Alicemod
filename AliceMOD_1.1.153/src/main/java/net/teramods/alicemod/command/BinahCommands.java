package net.teramods.alicemod.command;

import com.mojang.brigadier.arguments.FloatArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.BinahEntity;

import java.util.Comparator;

/** Operator-only administrative damage command for testing Binah's phase and groggy logic. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class BinahCommands {
    private static final double NEAREST_SEARCH_RADIUS = 256.0D;

    private BinahCommands() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("binah")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("damage")
                        // /binah damage <amount> — damages the nearest Binah in this dimension.
                        .then(Commands.argument("amount", FloatArgumentType.floatArg(0.1F, BinahEntity.BINAH_MAX_HEALTH))
                                .executes(context -> damageNearest(context.getSource(),
                                        FloatArgumentType.getFloat(context, "amount"))))
                        // /binah damage <target> <amount> — targets a selected Binah explicitly.
                        .then(Commands.argument("target", EntityArgument.entity())
                                .then(Commands.argument("amount", FloatArgumentType.floatArg(0.1F, BinahEntity.BINAH_MAX_HEALTH))
                                        .executes(context -> damageSelected(context.getSource(),
                                                EntityArgument.getEntity(context, "target"),
                                                FloatArgumentType.getFloat(context, "amount")))))));
    }

    private static int damageNearest(CommandSourceStack source, float amount) {
        Vec3 origin = source.getPosition();
        double radius = NEAREST_SEARCH_RADIUS;
        AABB search = new AABB(origin.x - radius, origin.y - radius, origin.z - radius,
                origin.x + radius, origin.y + radius, origin.z + radius);
        BinahEntity target = source.getLevel().getEntitiesOfClass(BinahEntity.class, search, BinahEntity::isAlive)
                .stream()
                .min(Comparator.comparingDouble(entity -> entity.distanceToSqr(origin)))
                .orElse(null);
        if (target == null) {
            source.sendFailure(Component.translatable("commands.alicemod.binah.damage.not_found"));
            return 0;
        }
        return applyDamage(source, target, amount);
    }

    private static int damageSelected(CommandSourceStack source, Entity selected, float amount) {
        if (!(selected instanceof BinahEntity target) || !target.isAlive()) {
            source.sendFailure(Component.translatable("commands.alicemod.binah.damage.invalid_target"));
            return 0;
        }
        return applyDamage(source, target, amount);
    }

    private static int applyDamage(CommandSourceStack source, BinahEntity target, float amount) {
        float applied = target.damageFromOperator(amount);
        if (applied <= 0.0F) {
            source.sendFailure(Component.translatable("commands.alicemod.binah.damage.phase_locked"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("commands.alicemod.binah.damage.success",
                Math.round(applied), Math.round(target.getHealth()), Math.round(target.getMaxHealth())), true);
        return Math.max(1, Math.round(applied));
    }
}
