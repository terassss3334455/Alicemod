package net.teramods.alicemod.mixin;

import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.teramods.alicemod.sovereign.NamelessPrincessAuthority;
import net.teramods.alicemod.sovereign.SovereignBossBarLifecycle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Server-side membership/visibility guard for the Princess presence boss bar. */
@Mixin(value = ServerBossEvent.class, priority = 2147483647)
public abstract class SovereignPrincessServerBossEventMixin {
    private ServerBossEvent alicemod$event() { return (ServerBossEvent)(Object)this; }

    @Inject(method = "addPlayer(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardAddPlayer(ServerPlayer player, CallbackInfo ci) {
        ServerBossEvent event = alicemod$event();
        if (SovereignBossBarLifecycle.isErased(event)) {
            ci.cancel();
            return;
        }
        if (NamelessPrincessAuthority.isPrincessBossBar(event)
                && !NamelessPrincessAuthority.isInternalBossBarMutation()) ci.cancel();
    }

    @Inject(method = "removePlayer(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void alicemod$guardRemovePlayer(ServerPlayer player, CallbackInfo ci) {
        ServerBossEvent event = alicemod$event();
        if (NamelessPrincessAuthority.isPrincessBossBar(event)
                && !NamelessPrincessAuthority.isInternalBossBarMutation()
                && !SovereignBossBarLifecycle.isErased(event)) ci.cancel();
    }

    @Inject(method = "removeAllPlayers()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$guardRemoveAllPlayers(CallbackInfo ci) {
        ServerBossEvent event = alicemod$event();
        if (NamelessPrincessAuthority.isPrincessBossBar(event)
                && !NamelessPrincessAuthority.isInternalBossBarMutation()
                && !SovereignBossBarLifecycle.isErased(event)) ci.cancel();
    }


    @Inject(method = "setVisible(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void alicemod$guardVisibility(boolean visible, CallbackInfo ci) {
        ServerBossEvent event = alicemod$event();
        if (SovereignBossBarLifecycle.isErased(event) && visible) {
            ci.cancel();
            return;
        }
        if (NamelessPrincessAuthority.isPrincessBossBar(event)
                && !NamelessPrincessAuthority.isInternalBossBarMutation()
                && !SovereignBossBarLifecycle.isErased(event)) ci.cancel();
    }
}
