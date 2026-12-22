package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Concrete equipment-setter guard; LivingEntity#setItemSlot is abstract in 1.20.1. */
@Mixin(value = Mob.class, priority = 2147483647)
public abstract class NamelessAegisForeignJarMobEquipmentMixin {
    @Inject(method = "setItemSlot(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockForeignJarEquipmentWrite(EquipmentSlot slot, ItemStack stack, CallbackInfo ci) {
        Mob self = (Mob)(Object)this;
        if (NamelessAegisForeignJarGate.shouldBlockEntityMutation(self, "Mob.setItemSlot")) ci.cancel();
    }
}
