package net.teramods.alicemod.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.teramods.alicemod.client.DivineAegisScreenGuard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Rejects foreign screen replacement/closure while Divine Aegis is active. */
@Mixin(Minecraft.class)
public abstract class DivineAegisMinecraftScreenGateMixin {
    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void alicemod$guardDivineScreenIngress(Screen next, CallbackInfo ci) {
        if (DivineAegisScreenGuard.shouldBlock((Minecraft)(Object)this, next)) ci.cancel();
    }
}
