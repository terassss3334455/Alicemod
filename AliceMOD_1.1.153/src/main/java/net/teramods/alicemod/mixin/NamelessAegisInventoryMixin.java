package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Name-independent guard for direct inventory-clearing and inventory-drop calls. */
@Mixin(value = Inventory.class, priority = 2147483647)
public abstract class NamelessAegisInventoryMixin {
    @Shadow @Final public Player player;

    @Inject(method = "clearContent()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$preserveAttunedAegisInventory(CallbackInfo ci) {
        if (this.player != null && NamelessAegisProtection.isSessionProtected(this.player)) ci.cancel();
    }

    /** Covers direct death-drop and cross-mod Inventory#dropAll calls, not just clearContent. */
    @Inject(method = "dropAll()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockAttunedAegisInventoryDrop(CallbackInfo ci) {
        if (this.player != null && NamelessAegisProtection.isSessionProtected(this.player)) ci.cancel();
    }
}
