package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

/**
 * Final Forge-event pass for the exact target of an AliceMOD-owned erasure.
 * This is additive: ordinary attacks and every non-owned target retain normal
 * event cancellation, protection, and death handling.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignOwnedAttackEvents {
    private SovereignOwnedAttackEvents() { }

    private static boolean isOwnedAttack(LivingEntity entity) {
        return SovereignPriorityController.isOwnedAbilityAttack(entity)
                && !NamelessAegisProtection.isDeathProtected(entity);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingAttack(LivingAttackEvent event) {
        if (isOwnedAttack(event.getEntity()) && event.isCancelable()) event.setCanceled(false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingHurt(LivingHurtEvent event) {
        if (!isOwnedAttack(event.getEntity())) return;
        if (event.isCancelable()) event.setCanceled(false);
        event.setAmount(Math.max(event.getAmount(), SovereignErasureService.TERMINAL_DAMAGE));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDamage(LivingDamageEvent event) {
        if (!isOwnedAttack(event.getEntity())) return;
        if (event.isCancelable()) event.setCanceled(false);
        event.setAmount(Math.max(event.getAmount(), SovereignErasureService.TERMINAL_DAMAGE));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (isOwnedAttack(event.getEntity()) && event.isCancelable()) event.setCanceled(false);
    }
}
