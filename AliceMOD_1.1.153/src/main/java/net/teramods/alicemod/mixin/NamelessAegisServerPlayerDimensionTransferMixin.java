package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.common.util.ITeleporter;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** ServerPlayer's Forge teleporter overload is a concrete override in the 1.20.1 path. */
@Mixin(value = ServerPlayer.class, priority = -100)
public abstract class NamelessAegisServerPlayerDimensionTransferMixin {
    @Inject(method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraftforge/common/util/ITeleporter;)Lnet/minecraft/world/entity/Entity;",
            at = @At("HEAD"), require = 0, remap = false)
    private void alicemod$beginServerPlayerAegisTransfer(ServerLevel destination, ITeleporter teleporter,
                                                          CallbackInfoReturnable<Entity> cir) {
        NamelessAegisProtection.beginDimensionTransfer((ServerPlayer)(Object)this);
    }

    @Inject(method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraftforge/common/util/ITeleporter;)Lnet/minecraft/world/entity/Entity;",
            at = @At("RETURN"), require = 0, remap = false)
    private void alicemod$endServerPlayerAegisTransfer(ServerLevel destination, ITeleporter teleporter,
                                                        CallbackInfoReturnable<Entity> cir) {
        NamelessAegisProtection.endDimensionTransfer((ServerPlayer)(Object)this);
    }
}
