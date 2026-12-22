package net.teramods.alicemod.item;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.teramods.alicemod.data.AliceData;

public class RecoveryTicketItem extends Item {
    public RecoveryTicketItem(Properties properties) { super(properties); }
    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && player instanceof ServerPlayer && AliceData.ownsAlice(player)) {
            long until = AliceData.getGraveCooldownUntil(player);
            if (until > System.currentTimeMillis()) {
                if (!player.getAbilities().instabuild) stack.shrink(1);
                AliceData.setGraveCooldownUntil(player, Math.max(System.currentTimeMillis(), until - 600_000L));
                player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.alicemod.cooldown_reduced"));
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
}
