package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import net.teramods.alicemod.sovereign.NamelessPlayerErasureService;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Concrete equipment-setter guard; LivingEntity#setItemSlot is abstract in 1.20.1. */
@Mixin(value = Player.class, priority = 2147483647)
public abstract class NamelessAegisForeignJarPlayerEquipmentMixin {
    @Inject(method = "setItemSlot(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarEquipmentWrite(EquipmentSlot slot, ItemStack stack, CallbackInfo ci) {
        Player self = (Player)(Object)this;
        if (NamelessPlayerErasureService.shouldBlockExternalMutation(self)
                || NamelessAegisForeignJarGate.shouldBlockEntityMutation(self, "Player.setItemSlot")) ci.cancel();
    }

    @Inject(method = "setItemSlot(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("RETURN"), require = 0)
    private void alicemod$invalidateAegisWearerSnapshot(EquipmentSlot slot, ItemStack stack, CallbackInfo ci) {
        if (slot == EquipmentSlot.CHEST) NamelessPrincessDomain.invalidateAegisWearerCache((Player)(Object)this);
    }
}
