package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Isolated equipment ingress guard. LivingEntity#setItemSlot is abstract in 1.20.1,
 * so it cannot safely host a HEAD injector; onEquipItem is the concrete callback.
 */
@Mixin(value = LivingEntity.class, priority = 2147483647)
public abstract class NamelessAegisForeignJarEquipmentMixin {
    @Inject(method = "onEquipItem(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarEquipmentChange(EquipmentSlot slot, ItemStack oldStack,
                                                          ItemStack newStack, CallbackInfo ci) {
        LivingEntity self = (LivingEntity)(Object)this;
        if (NamelessAegisForeignJarGate.shouldBlockEntityMutation(self, "LivingEntity.onEquipItem")) {
            ci.cancel();
        }
    }

    @Inject(method = "onEquipItem(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("RETURN"), require = 0)
    private void alicemod$invalidateAegisWearerSnapshot(EquipmentSlot slot, ItemStack oldStack,
                                                          ItemStack newStack, CallbackInfo ci) {
        if (slot == EquipmentSlot.CHEST) NamelessPrincessDomain.invalidateAegisWearerCache((LivingEntity)(Object)this);
    }
}
