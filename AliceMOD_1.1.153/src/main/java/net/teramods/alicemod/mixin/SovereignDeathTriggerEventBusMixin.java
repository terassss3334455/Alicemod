package net.teramods.alicemod.mixin;

import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.IEventBusInvokeDispatcher;
import net.teramods.alicemod.sovereign.SovereignDeathTriggerGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Stops death-trigger subscriber classes at the Forge EventBus entrance for one exact
 * erasure target. Returning false for LivingDeathEvent allows vanilla death to continue;
 * loot/XP events return true so those side effects are cancelled without running listeners.
 */
@Pseudo
@Mixin(targets = "net.minecraftforge.eventbus.EventBus", remap = false, priority = 2147483647)
public abstract class SovereignDeathTriggerEventBusMixin {
    @Inject(method = "post(Lnet/minecraftforge/eventbus/api/Event;)Z", at = @At("HEAD"),
            cancellable = true, remap = false, require = 0)
    private void alicemod$filterDeathTriggerPost(Event event, CallbackInfoReturnable<Boolean> cir) {
        alicemod$filter(event, cir);
    }

    @Inject(method = "post(Lnet/minecraftforge/eventbus/api/Event;Lnet/minecraftforge/eventbus/api/IEventBusInvokeDispatcher;)Z",
            at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void alicemod$filterDeathTriggerPostWithDispatcher(Event event, IEventBusInvokeDispatcher dispatcher,
                                                               CallbackInfoReturnable<Boolean> cir) {
        alicemod$filter(event, cir);
    }

    private void alicemod$filter(Event event, CallbackInfoReturnable<Boolean> cir) {
        if (!SovereignDeathTriggerGate.shouldSuppressDispatch(event)) return;
        cir.setReturnValue(SovereignDeathTriggerGate.shouldCancelAction(event));
    }
}
