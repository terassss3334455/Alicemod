package net.teramods.alicemod.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Client fallback: an Aegis wearer must not be shown a false death screen. */
@Mixin(Minecraft.class)
public abstract class NamelessAegisDeathScreenMixin {
    @Inject(method = "setScreen(Lnet/minecraft/client/gui/screens/Screen;)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$rejectFalseAegisDeathScreen(Screen screen, CallbackInfo ci) {
        if (!(screen instanceof DeathScreen)) return;
        Minecraft minecraft = (Minecraft)(Object)this;
        Player player = minecraft.player;
        if (player == null || !NamelessAegisProtection.isCurrentlyWearing(player)) return;
        if (!Float.isFinite(player.getHealth()) || player.getHealth() <= 0.0F) player.setHealth(1.0F);
        ci.cancel();
    }
}
