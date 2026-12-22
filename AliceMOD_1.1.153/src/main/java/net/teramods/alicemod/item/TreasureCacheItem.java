package net.teramods.alicemod.item;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.data.AliceData;

/** A right-click supply box with server-authoritative random rewards. */
public final class TreasureCacheItem extends Item {
    public TreasureCacheItem(Properties properties) { super(properties); }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack cache = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.sidedSuccess(cache, true);
        if (!(player instanceof ServerPlayer)) return InteractionResultHolder.pass(cache);
        if (!player.getAbilities().instabuild) cache.shrink(1);

        ItemStack reward = switch (player.getRandom().nextInt(8)) {
            case 0 -> new ItemStack(AliceMOD.REPORT.get(), 4 + player.getRandom().nextInt(7));
            case 1 -> new ItemStack(AliceMOD.TECH_NOTE.get(), 2 + player.getRandom().nextInt(5));
            case 2 -> new ItemStack(AliceMOD.SKILL_DISC.get(), 1 + player.getRandom().nextInt(3));
            case 3 -> new ItemStack(AliceMOD.TACTICAL_BD.get(), 1 + player.getRandom().nextInt(2));
            case 4 -> new ItemStack(AliceMOD.ARONA_COIN.get(), 4 + player.getRandom().nextInt(7));
            case 5 -> new ItemStack(AliceMOD.DIAMOND_ARCHIVE.get(), 1 + player.getRandom().nextInt(2));
            case 6 -> new ItemStack(AliceMOD.ANCIENT_ARTIFACT.get(), 1);
            default -> new ItemStack(Items.AMETHYST_SHARD, 4 + player.getRandom().nextInt(9));
        };
        AliceData.give(player, reward);
        player.sendSystemMessage(Component.translatable("message.alicemod.treasure_opened", reward.getHoverName(), reward.getCount()));
        return InteractionResultHolder.sidedSuccess(cache, false);
    }
}
