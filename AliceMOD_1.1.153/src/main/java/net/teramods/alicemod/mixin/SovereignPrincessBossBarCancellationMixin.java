package net.teramods.alicemod.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import net.minecraftforge.eventbus.api.Event;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Client-side last line of defense against cancellation of the Princess boss-bar overlay. */
@Pseudo
@Mixin(value = Event.class, remap = false, priority = 2147483647)
public abstract class SovereignPrincessBossBarCancellationMixin {
    @Inject(method = "setCanceled(Z)V", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private void alicemod$keepPrincessBossBarOverlay(boolean canceled, CallbackInfo ci) {
        if (!canceled || !((Object)this instanceof CustomizeGuiOverlayEvent.BossEventProgress event)) return;
        Component name = event.getBossEvent().getName();
        if (name.getContents() instanceof TranslatableContents translated
                && "boss.alicemod.nameless_princess".equals(translated.getKey())) {
            ci.cancel();
        }
    }
}
