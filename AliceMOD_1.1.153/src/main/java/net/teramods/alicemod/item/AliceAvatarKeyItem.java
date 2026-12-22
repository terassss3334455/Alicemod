package net.teramods.alicemod.item;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.data.AliceData;
import net.teramods.alicemod.util.AliceTransformationService;

/** Toggles the Alice avatar form. The item is reusable; the owned Alice profile supplies all stats. */
public final class AliceAvatarKeyItem extends Item {
    public AliceAvatarKeyItem(Properties properties) { super(properties); }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.sidedSuccess(stack, true);
        if (!(player instanceof ServerPlayer serverPlayer) || !AliceData.ownsAlice(serverPlayer)) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.alicemod.avatar_requires_alice"));
            return InteractionResultHolder.fail(stack);
        }
        try {
            if (AliceTransformationService.isTransformed(serverPlayer)) {
                AliceTransformationService.deactivate(serverPlayer, true);
            } else {
                AliceTransformationService.activate(serverPlayer);
            }
            return InteractionResultHolder.sidedSuccess(stack, false);
        } catch (RuntimeException | LinkageError failure) {
            AliceMOD.LOGGER.error("Alice Avatar Key action failed for {}; player state was left recoverable",
                    serverPlayer.getGameProfile().getName(), failure);
            serverPlayer.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.alicemod.action_failed"));
            return InteractionResultHolder.fail(stack);
        }
    }
}
