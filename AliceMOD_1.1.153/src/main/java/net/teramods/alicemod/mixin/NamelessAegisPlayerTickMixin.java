package net.teramods.alicemod.mixin;

import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Player.class, priority = -100)
public abstract class NamelessAegisPlayerTickMixin {
    @Inject(method = "tick()V", at = @At("TAIL"), require = 0)
    private void alicemod$markAttunedPlayerTick(CallbackInfo ci) {
        NamelessAegisProtection.markPlayerTicked((Player)(Object)this);
    }
}
