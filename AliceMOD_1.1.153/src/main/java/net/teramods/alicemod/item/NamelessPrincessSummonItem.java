package net.teramods.alicemod.item;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.sovereign.NamelessPrincessSummonService;

/** Survival-craftable end-game key that begins the Nameless Princess Actor reconstruction ritual. */
public final class NamelessPrincessSummonItem extends Item {
    public NamelessPrincessSummonItem(Properties properties) { super(properties.stacksTo(1)); }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.sidedSuccess(stack, true);
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResultHolder.fail(stack);

        Vec3 direction = player.getLookAngle().normalize();
        Vec3 spawn = player.position().add(direction.scale(18.0D)).add(0.0D, 7.0D, 0.0D);
        BlockPos spawnBlock = BlockPos.containing(spawn);
        if (!serverPlayer.serverLevel().hasChunkAt(spawnBlock)) {
            serverPlayer.sendSystemMessage(Component.translatable("message.alicemod.princess_summon_chunk_unloaded"));
            return InteractionResultHolder.fail(stack);
        }
        if (!serverPlayer.serverLevel().getWorldBorder().isWithinBounds(spawnBlock)) {
            serverPlayer.sendSystemMessage(Component.translatable("message.alicemod.princess_summon_outside_border"));
            return InteractionResultHolder.fail(stack);
        }

        String summonStatus = NamelessPrincessSummonService.requestAt(
                serverPlayer, spawn, player.getYRot() + 180.0F);
        if (!"STARTED".equals(summonStatus)) {
            Component feedback = switch (summonStatus) {
                case "PREPARING" -> Component.translatable("message.alicemod.nameless_region_preparing");
                case "ACTIVE" -> Component.translatable("message.alicemod.nameless_region_ready");
                case "DEFEATED" -> Component.translatable("message.alicemod.nameless_princess_defeated");
                case "REJECTED" -> Component.translatable("message.alicemod.nameless_runtime_failed");
                default -> Component.translatable("message.alicemod.nameless_region_preparing");
            };
            serverPlayer.sendSystemMessage(feedback);
            return InteractionResultHolder.fail(stack);
        }
        if (!player.getAbilities().instabuild) stack.shrink(1);
        serverPlayer.getCooldowns().addCooldown(this, 100);
        serverPlayer.sendSystemMessage(Component.translatable("message.alicemod.princess_summon_started"));
        return InteractionResultHolder.success(stack);
    }
}
