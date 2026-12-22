package net.teramods.alicemod.mixin;

import net.minecraft.server.MinecraftServer;
import net.teramods.alicemod.sovereign.SovereignWorldReentryService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Scopes the one-shot entity-save override to the actual integrated-server stop lifecycle. */
@Mixin(value = MinecraftServer.class, remap = true)
public abstract class SovereignMinecraftServerReentrySaveMixin {
    @Inject(method = "stopServer()V", at = @At("HEAD"), require = 1)
    private void alicemod$beginEntitySaveSuppression(CallbackInfo ci) {
        SovereignWorldReentryService.beginEntitySaveSuppressionForStop((MinecraftServer) (Object) this);
    }

    @Inject(method = "stopServer()V", at = @At("RETURN"), require = 1)
    private void alicemod$endEntitySaveSuppression(CallbackInfo ci) {
        SovereignWorldReentryService.endEntitySaveSuppressionForStop((MinecraftServer) (Object) this);
    }
}
