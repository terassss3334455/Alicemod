package net.teramods.alicemod.item;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraftforge.network.NetworkHooks;
import net.teramods.alicemod.menu.AliceTabletMenu;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.NetworkHandler;

public class AliceTabletItem extends Item {
    public AliceTabletItem(Properties properties) { super(properties); }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) open(serverPlayer, 0);
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    /** Shift + right-clicking a block opens the roster app directly. */
    @Override public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        Level level = context.getLevel();
        // Graves own their own right-click interaction, even while the tablet is held.
        // Without this guard, Shift+right-click is consumed here before the grave block
        // can recover the owner's stored Alice.
        if (level.getBlockState(context.getClickedPos()).is(AliceMOD.GRAVE_BLOCK.get())) {
            return InteractionResult.PASS;
        }
        if (player != null && player.isShiftKeyDown()) {
            if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) open(serverPlayer, 1);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    private static void open(ServerPlayer player, int initialPage) {
        AliceMOD.LOGGER.info("[AliceTabletDiag][SERVER] open requested initialPage={} heldTablet={} menuBefore={}",
                initialPage, player.getMainHandItem().is(AliceMOD.TABLET.get()) || player.getOffhandItem().is(AliceMOD.TABLET.get()),
                player.containerMenu.getClass().getName());
        MenuProvider provider = new MenuProvider() {
            @Override public Component getDisplayName() { return Component.translatable("screen.alicemod.tablet"); }
            @Override public AliceTabletMenu createMenu(int id, net.minecraft.world.entity.player.Inventory inv, Player p) {
                return new AliceTabletMenu(id, inv);
            }
        };
        NetworkHooks.openScreen(player, provider, buffer -> buffer.writeVarInt(initialPage));
        // Menus may be opened long after login; refresh the terminal snapshot on every open.
        NetworkHandler.syncTo(player);
    }
}
