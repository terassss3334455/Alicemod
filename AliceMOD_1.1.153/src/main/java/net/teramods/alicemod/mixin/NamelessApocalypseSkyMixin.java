package net.teramods.alicemod.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import net.teramods.alicemod.client.NamelessPrincessVfxRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Client-only hooks into Minecraft's own ClientLevel sky queries. */
@Mixin(ClientLevel.class)
public abstract class NamelessApocalypseSkyMixin {
    @Inject(method = "getSkyColor(Lnet/minecraft/world/phys/Vec3;F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("RETURN"), cancellable = true, require = 0)
    private void alicemod$replaceActualSkyColor(Vec3 cameraPosition, float partialTick,
                                                 CallbackInfoReturnable<Vec3> cir) {
        cir.setReturnValue(NamelessPrincessVfxRenderer.applyApocalypseSkyColor(cir.getReturnValue(),
                (ClientLevel)(Object)this));
    }

    @Inject(method = "getCloudColor(F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("RETURN"), cancellable = true, require = 0)
    private void alicemod$replaceActualCloudColor(float partialTick,
                                                   CallbackInfoReturnable<Vec3> cir) {
        cir.setReturnValue(NamelessPrincessVfxRenderer.applyApocalypseCloudColor(cir.getReturnValue(),
                (ClientLevel)(Object)this));
    }

    @Inject(method = "getStarBrightness(F)F", at = @At("RETURN"), cancellable = true, require = 0)
    private void alicemod$revealStarsThroughTheEclipse(float partialTick,
                                                        CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(NamelessPrincessVfxRenderer.applyApocalypseStarBrightness(cir.getReturnValue(),
                (ClientLevel)(Object)this));
    }
}
