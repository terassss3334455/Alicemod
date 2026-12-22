package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.common.util.ITeleporter;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.NamelessAegisForeignJarGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Entity.class, priority = -100)
public abstract class NamelessAegisDimensionTransferMixin {
    @Inject(method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;)Lnet/minecraft/world/entity/Entity;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$beginAegisDimensionChange(ServerLevel destination, CallbackInfoReturnable<Entity> cir) {
        Entity self = (Entity)(Object)this;
        if (self instanceof net.minecraft.world.entity.player.Player player
                && NamelessAegisForeignJarGate.shouldBlock(player, "Entity.changeDimension")) {
            cir.setReturnValue(null);
            return;
        }
        NamelessAegisProtection.beginDimensionTransfer(self);
    }

    @Inject(method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;)Lnet/minecraft/world/entity/Entity;",
            at = @At("RETURN"), require = 0)
    private void alicemod$endAegisDimensionChange(ServerLevel destination, CallbackInfoReturnable<Entity> cir) {
        NamelessAegisProtection.endDimensionTransfer((Entity)(Object)this);
    }

    @Inject(method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraftforge/common/util/ITeleporter;)Lnet/minecraft/world/entity/Entity;",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void alicemod$beginAegisTeleporterChange(ServerLevel destination, ITeleporter teleporter,
                                                      CallbackInfoReturnable<Entity> cir) {
        Entity self = (Entity)(Object)this;
        if (self instanceof net.minecraft.world.entity.player.Player player
                && NamelessAegisForeignJarGate.shouldBlock(player, "Entity.changeDimension(ITeleporter)")) {
            cir.setReturnValue(null);
            return;
        }
        NamelessAegisProtection.beginDimensionTransfer(self);
    }

    @Inject(method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraftforge/common/util/ITeleporter;)Lnet/minecraft/world/entity/Entity;",
            at = @At("RETURN"), require = 0, remap = false)
    private void alicemod$endAegisTeleporterChange(ServerLevel destination, ITeleporter teleporter,
                                                    CallbackInfoReturnable<Entity> cir) {
        NamelessAegisProtection.endDimensionTransfer((Entity)(Object)this);
    }
}
