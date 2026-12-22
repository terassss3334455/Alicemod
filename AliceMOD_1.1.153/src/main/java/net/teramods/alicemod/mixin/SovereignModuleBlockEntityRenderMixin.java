package net.teramods.alicemod.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.teramods.alicemod.client.ClientSovereignIsolation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Removes block-entity representations whose implementation JAR has an explicit module tombstone. */
@Mixin(value = BlockEntityRenderDispatcher.class, priority = 2147483647)
public abstract class SovereignModuleBlockEntityRenderMixin {
    @Inject(method = "render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$suppressSelectedModuleBlockEntity(BlockEntity blockEntity, float partialTick,
                                                             PoseStack pose, MultiBufferSource buffers,
                                                             CallbackInfo ci) {
        if (blockEntity == null) return;
        boolean sealed = ClientSovereignIsolation.suppressSourceClass(blockEntity.getClass());
        if (!sealed) {
            try {
                var renderer = ((BlockEntityRenderDispatcher)(Object)this).getRenderer(blockEntity);
                sealed = renderer != null && ClientSovereignIsolation.suppressSourceClass(renderer.getClass());
            } catch (Throwable ignored) { }
        }
        if (sealed) ci.cancel();
    }
}
