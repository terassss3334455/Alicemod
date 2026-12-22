package net.teramods.alicemod.mixin;

import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.Event;
import net.teramods.alicemod.sovereign.NamelessAegisProtection;
import net.teramods.alicemod.sovereign.SovereignPriorityController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Final cancellation guard for Forge's common living-damage events.
 * Unlike a LOWEST-priority listener, this prevents a later listener from re-cancelling
 * an event for the exact entity already owned by an AliceMOD terminal attack.
 */
@Pseudo
@Mixin(value = Event.class, remap = false, priority = 2147483647)
public abstract class SovereignForgeEventCancellationMixin {
    @Inject(method = "setCanceled(Z)V", at = @At("HEAD"), cancellable = true,
            remap = false, require = 0)
    private void alicemod$denyForeignDamageCancellation(boolean canceled, CallbackInfo ci) {
        if (!canceled || !alicemod$isOwnedLivingDamageEvent()) return;
        ci.cancel();
    }

    private boolean alicemod$isOwnedLivingDamageEvent() {
        Object event = this;
        if (!(event instanceof LivingEvent livingEvent)) return false;
        if (!(event instanceof LivingAttackEvent || event instanceof LivingHurtEvent
                || event instanceof LivingDamageEvent || event instanceof LivingDeathEvent)) return false;
        var target = livingEvent.getEntity();
        if (target == null || target instanceof net.minecraft.world.entity.player.Player
                || NamelessAegisProtection.isDeathProtected(target)) return false;
        return SovereignPriorityController.isOwnedAbilityAttack(target)
                || SovereignPriorityController.isFinalizing(target)
                || SovereignPriorityController.isOwnedCombatAttack(target);
    }
}
