package net.teramods.alicemod.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluid;
import net.teramods.alicemod.sovereign.NamelessPrincessDomain;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stops third-party entity/block/fluid tick bodies only inside the active Princess domain. */
@Mixin(ServerLevel.class)
public abstract class NamelessPrincessExternalTickMixin {
    @Inject(method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void alicemod$suspendForeignEntityTick(Entity entity, CallbackInfo ci) {
        if (NamelessPrincessDomain.shouldSuspendExternalEntity(entity)) ci.cancel();
    }

    @Inject(method = "tickPassenger(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true)
    private void alicemod$suspendForeignPassengerTick(Entity vehicle, Entity passenger, CallbackInfo ci) {
        if (NamelessPrincessDomain.shouldSuspendExternalEntity(passenger)) ci.cancel();
    }

    @Inject(method = "tickBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$suspendForeignBlockTick(BlockPos pos, Block block, CallbackInfo ci) {
        if (NamelessPrincessDomain.shouldSuspendExternalBlock((ServerLevel)(Object)this, pos, block)) ci.cancel();
    }

    @Inject(method = "tickFluid(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/material/Fluid;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$suspendForeignFluidTick(BlockPos pos, Fluid fluid, CallbackInfo ci) {
        if (NamelessPrincessDomain.shouldSuspendExternalFluid((ServerLevel)(Object)this, pos, fluid)) ci.cancel();
    }
}
