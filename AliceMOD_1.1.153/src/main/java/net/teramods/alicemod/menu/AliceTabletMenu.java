package net.teramods.alicemod.menu;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.data.AliceData;

/** Tablet menu contains only the player's normal inventory; currency is managed by the terminal UI. */
public class AliceTabletMenu extends AbstractContainerMenu {
    private final Inventory inventory;
    private int initialPage;
    private boolean diagnosticInvalidLogged;

    public AliceTabletMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory);
        this.initialPage = Math.max(0, Math.min(4, data.readVarInt()));
    }

    public AliceTabletMenu(int id, Inventory inventory) {
        super(AliceMOD.TABLET_MENU.get(), id);
        this.inventory = inventory;
        // Keep the inventory usable for skill materials and shop rewards, but place it in
        // its own compact resource strip below the Blue Archive-style terminal panels.
        for (int row = 0; row < 3; ++row) {
            for (int col = 0; col < 9; ++col) {
                addSlot(new Slot(inventory, col + row * 9 + 9, 189 + col * 18, 192 + row * 18));
            }
        }
        for (int col = 0; col < 9; ++col) {
            addSlot(new Slot(inventory, col, 189 + col * 18, 252));
        }
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        ItemStack original = ItemStack.EMPTY;
        if (index < 0 || index >= slots.size()) return original;
        Slot slot = slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack stack = slot.getItem();
            original = stack.copy();
            // Main inventory (0..26) and hotbar (27..35) retain vanilla shift-click behavior.
            if (index < 27) {
                if (!moveItemStackTo(stack, 27, 36, false)) return ItemStack.EMPTY;
            } else if (!moveItemStackTo(stack, 0, 27, false)) {
                return ItemStack.EMPTY;
            }
            if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
            else slot.setChanged();
        }
        return original;
    }

    @Override public boolean stillValid(Player player) {
        if (player.isRemoved()) { logInvalid("player removed"); return false; }
        for (ItemStack stack : player.getInventory().items) if (stack.is(AliceMOD.TABLET.get())) return true;
        if (player.getOffhandItem().is(AliceMOD.TABLET.get())) return true;
        logInvalid("tablet no longer in inventory/offhand");
        return false;
    }

    private void logInvalid(String reason) {
        if (diagnosticInvalidLogged) return;
        diagnosticInvalidLogged = true;
        AliceMOD.LOGGER.warn("[AliceTabletDiag][SERVER] menu became invalid reason={} menuId={} slots={}", reason, containerId, slots.size());
    }

    public int getInitialPage() { return initialPage; }
    public int getDiamonds() { return AliceData.getDiamonds(inventory.player); }
    public boolean ownsAlice() { return AliceData.ownsAlice(inventory.player); }
    public int getLevel() { return AliceData.getLevel(inventory.player); }
    public int getBondLevel() { return AliceData.getBondLevel(inventory.player); }
}
