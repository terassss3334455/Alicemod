package net.teramods.alicemod.mixin;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.teramods.alicemod.client.ClientSovereignIsolation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Prevents new sounds from a namespace whose entity implementation has been experimentally isolated. */
@Mixin(SoundManager.class)
public abstract class SovereignSoundManagerIsolationMixin {
    @Inject(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$blockIsolatedModSounds(SoundInstance sound, CallbackInfo ci) {
        if (sound != null && ClientSovereignIsolation.suppressSound(sound.getLocation(), sound)) ci.cancel();
    }
}
