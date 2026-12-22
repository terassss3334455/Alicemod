package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.Container;
import java.util.function.Predicate;
import net.minecraft.world.item.ItemStack;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Generic inventory mutation ingress guard for attuned wearers. */
@Mixin(value = Inventory.class, priority = 2147483647)
public abstract class NamelessAegisPlayerInventoryIngressMixin {
    @Shadow @Final public Player player;

    @Unique
    private boolean alicemod$rejectForeignInventoryMutation(String operation) {
        return player != null && NamelessAegisForeignJarGate.shouldBlock(player, operation);
    }

    @Inject(method = "setItem(ILnet/minecraft/world/item/ItemStack;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardInventorySet(int slot, ItemStack stack, CallbackInfo ci) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.setItem")) ci.cancel();
    }

    @Inject(method = "removeItem(II)Lnet/minecraft/world/item/ItemStack;", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardInventoryRemove(int slot, int amount, CallbackInfoReturnable<ItemStack> cir) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.removeItem")) cir.setReturnValue(ItemStack.EMPTY);
    }

    @Inject(method = "removeItemNoUpdate(I)Lnet/minecraft/world/item/ItemStack;", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardInventoryRemoveNoUpdate(int slot, CallbackInfoReturnable<ItemStack> cir) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.removeItemNoUpdate")) cir.setReturnValue(ItemStack.EMPTY);
    }

    @Inject(method = "clearContent()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$guardInventoryClear(CallbackInfo ci) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.clearContent")) ci.cancel();
    }

    @Inject(method = "replaceWith(Lnet/minecraft/world/entity/player/Inventory;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardInventoryReplace(Inventory other, CallbackInfo ci) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.replaceWith")) ci.cancel();
    }

    @Inject(method = "removeItem(Lnet/minecraft/world/item/ItemStack;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardInventoryRemoveStack(ItemStack stack, CallbackInfo ci) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.removeItem(stack)")) ci.cancel();
    }

    @Inject(method = "clearOrCountMatchingItems(Ljava/util/function/Predicate;ILnet/minecraft/world/Container;)I",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$guardInventoryPredicateRemoval(Predicate<ItemStack> predicate, int maxCount,
            Container craftingInventory, CallbackInfoReturnable<Integer> cir) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.clearOrCountMatchingItems")) cir.setReturnValue(0);
    }

    @Inject(method = "hurtArmor(Lnet/minecraft/world/damagesource/DamageSource;F[I)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardArmorDurability(DamageSource source, float amount, int[] slots, CallbackInfo ci) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.hurtArmor")) ci.cancel();
    }

    @Inject(method = "dropAll()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$guardInventoryDropAll(CallbackInfo ci) {
        if (alicemod$rejectForeignInventoryMutation("Inventory.dropAll")) ci.cancel();
    }
}
