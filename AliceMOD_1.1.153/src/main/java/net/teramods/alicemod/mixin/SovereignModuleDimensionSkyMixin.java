package net.teramods.alicemod.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.teramods.alicemod.client.ClientSovereignIsolation;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suppresses a custom dimension-sky implementation when its effects class belongs to a sealed JAR. */
@Mixin(value = LevelRenderer.class, priority = 2147483647)
public abstract class SovereignModuleDimensionSkyMixin {
    @Inject(method = "renderSky", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$suppressSelectedModuleDimensionSky(PoseStack pose, Matrix4f projection,
                                                              float partialTick, Camera camera,
                                                              boolean renderBlockOutline, Runnable setupFog,
                                                              CallbackInfo ci) {
        var level = Minecraft.getInstance().level;
        if (level != null && level.effects() != null
                && ClientSovereignIsolation.suppressSourceClass(level.effects().getClass())) ci.cancel();
    }
}
