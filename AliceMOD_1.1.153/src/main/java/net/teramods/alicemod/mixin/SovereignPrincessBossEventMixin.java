package net.teramods.alicemod.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.world.BossEvent;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Prevents foreign code from changing the Princess boss-bar content or display mode. */
@Mixin(value = BossEvent.class, priority = 2147483647)
public abstract class SovereignPrincessBossEventMixin {
    private boolean alicemod$isPrincessBar() {
        return NamelessPrincessAuthority.isPrincessBossBar((BossEvent)(Object)this);
    }

    @Inject(method = "setName(Lnet/minecraft/network/chat/Component;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardName(Component name, CallbackInfo ci) {
        if (alicemod$isPrincessBar() && !NamelessPrincessAuthority.isInternalBossBarMutation()) ci.cancel();
    }

    @Inject(method = "setProgress(F)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$guardProgress(float progress, CallbackInfo ci) {
        if (alicemod$isPrincessBar() && !NamelessPrincessAuthority.isInternalBossBarMutation()) ci.cancel();
    }

    @Inject(method = "setColor(Lnet/minecraft/world/BossEvent$BossBarColor;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardColor(BossEvent.BossBarColor color, CallbackInfo ci) {
        if (alicemod$isPrincessBar() && !NamelessPrincessAuthority.isInternalBossBarMutation()) ci.cancel();
    }

    @Inject(method = "setOverlay(Lnet/minecraft/world/BossEvent$BossBarOverlay;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardOverlay(BossEvent.BossBarOverlay overlay, CallbackInfo ci) {
        if (alicemod$isPrincessBar() && !NamelessPrincessAuthority.isInternalBossBarMutation()) ci.cancel();
    }

    @Inject(method = "setDarkenScreen(Z)Lnet/minecraft/world/BossEvent;", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardDarkenScreen(boolean value, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<BossEvent> cir) {
        if (alicemod$isPrincessBar() && !NamelessPrincessAuthority.isInternalBossBarMutation()) cir.setReturnValue((BossEvent)(Object)this);
    }

    @Inject(method = "setPlayBossMusic(Z)Lnet/minecraft/world/BossEvent;", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardBossMusic(boolean value, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<BossEvent> cir) {
        if (alicemod$isPrincessBar() && !NamelessPrincessAuthority.isInternalBossBarMutation()) cir.setReturnValue((BossEvent)(Object)this);
    }

    @Inject(method = "setCreateWorldFog(Z)Lnet/minecraft/world/BossEvent;", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardWorldFog(boolean value, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<BossEvent> cir) {
        if (alicemod$isPrincessBar() && !NamelessPrincessAuthority.isInternalBossBarMutation()) cir.setReturnValue((BossEvent)(Object)this);
    }
}
