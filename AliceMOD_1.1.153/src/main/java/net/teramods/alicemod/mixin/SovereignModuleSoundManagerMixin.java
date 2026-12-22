package net.teramods.alicemod.mixin;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.teramods.alicemod.client.ClientSovereignIsolation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stops sound instances owned by a JAR explicitly sealed by the Digital Severance Blade. */
@Mixin(value = SoundManager.class, priority = 2147483647)
public abstract class SovereignModuleSoundManagerMixin {
    @Inject(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$suppressSelectedModuleSound(SoundInstance sound, CallbackInfo ci) {
        if (sound != null && ClientSovereignIsolation.suppressSound(sound.getLocation(), sound)) ci.cancel();
    }

    @Inject(method = "playDelayed(Lnet/minecraft/client/resources/sounds/SoundInstance;I)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$suppressSelectedModuleDelayedSound(SoundInstance sound, int delay, CallbackInfo ci) {
        if (sound != null && ClientSovereignIsolation.suppressSound(sound.getLocation(), sound)) ci.cancel();
    }

    @Inject(method = "queueTickingSound(Lnet/minecraft/client/resources/sounds/TickableSoundInstance;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$suppressSelectedModuleTickingSound(
            net.minecraft.client.resources.sounds.TickableSoundInstance sound, CallbackInfo ci) {
        if (sound != null && ClientSovereignIsolation.suppressSound(sound.getLocation(), sound)) ci.cancel();
    }
}
