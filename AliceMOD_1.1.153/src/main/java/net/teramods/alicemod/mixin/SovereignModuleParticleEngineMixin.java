package net.teramods.alicemod.mixin;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.teramods.alicemod.client.ClientSovereignIsolation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Rejects future particle instances whose implementation class came from a sealed JAR. */
@Mixin(value = ParticleEngine.class, priority = 2147483647)
public abstract class SovereignModuleParticleEngineMixin {
    @Inject(method = "add(Lnet/minecraft/client/particle/Particle;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$rejectSelectedModuleParticle(Particle particle, CallbackInfo ci) {
        if (particle != null && ClientSovereignIsolation.suppressSourceClass(particle.getClass())) ci.cancel();
    }
}
