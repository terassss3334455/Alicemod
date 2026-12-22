package net.teramods.alicemod.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.multiplayer.ClientLevel;
import net.teramods.alicemod.client.NamelessPrincessVfxRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Adds the apocalyptic horizon to Minecraft's own sunrise mesh. */
@Mixin(DimensionSpecialEffects.class)
public abstract class NamelessApocalypseSkyEffectsMixin {
    @Inject(method = "getSunriseColor(FF)[F", at = @At("RETURN"), cancellable = true, require = 0)
    private void alicemod$replaceVanillaHorizonBand(float timeOfDay, float partialTick,
                                                    CallbackInfoReturnable<float[]> cir) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        cir.setReturnValue(NamelessPrincessVfxRenderer.applyApocalypseSunriseColor(cir.getReturnValue(), level));
    }
}
