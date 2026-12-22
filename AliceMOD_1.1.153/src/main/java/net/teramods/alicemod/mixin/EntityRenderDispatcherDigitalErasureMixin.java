package net.teramods.alicemod.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.teramods.alicemod.client.AliceVfxRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hides any LivingEntity renderer after the opening 0.6 seconds of an authorized digital erasure.
 * Hooking the dispatcher rather than LivingEntityRenderer also covers GeoEntityRenderer and
 * modded renderers that do not post RenderLivingEvent.Pre.
 */
@Mixin(value = EntityRenderDispatcher.class, priority = 2147483647)
public abstract class EntityRenderDispatcherDigitalErasureMixin {
    @Inject(method = "render(Lnet/minecraft/world/entity/Entity;DDDFFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("HEAD"), cancellable = true)
    private void alicemod$hideAnyLivingRendererDuringDigitalErasure(Entity entity, double x, double y, double z,
                                                                     float yaw, float partialTick, PoseStack pose,
                                                                     MultiBufferSource buffers, int packedLight,
                                                                     CallbackInfo ci) {
        if (!(entity instanceof Player)
                && (net.teramods.alicemod.client.ClientSovereignIsolation.suppressEntity(entity)
                    || net.teramods.alicemod.client.SovereignBladeTrialClient.shouldHideEntity(entity)
                    || (entity instanceof LivingEntity && AliceVfxRenderer.shouldHideErasureModel(entity.getId())))) {
            ci.cancel();
        }
    }
}
