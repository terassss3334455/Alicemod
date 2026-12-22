package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

/**
 * Observes the exact Player terminal-hit event path without overriding another
 * event subscriber's cancellation or damage policy. The owning Aegis exception
 * is handled separately by a target-scoped permit inside AliceMOD.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignFinalHitEvents {
    private SovereignFinalHitEvents() { }

    private static boolean exactPlayerVictim(LivingEntity entity) {
        return entity instanceof Player && !entity.level().isClientSide
                && SovereignPriorityController.isFinalizing(entity);
    }

    private static void recordCanceled(String phase, LivingEntity entity, boolean canceled) {
        if (!canceled || !exactPlayerVictim(entity)) return;
        SovereignDamageSystem.recordDeliveryOutcome(null, entity,
                SovereignDamageSystem.DeliveryOutcome.PROTECTED,
                "forge-event-canceled-at-" + phase + "; cancellation-preserved");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingAttack(LivingAttackEvent event) {
        if (event != null) recordCanceled("LivingAttackEvent", event.getEntity(), event.isCanceled());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingHurt(LivingHurtEvent event) {
        if (event != null) recordCanceled("LivingHurtEvent", event.getEntity(), event.isCanceled());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDamage(LivingDamageEvent event) {
        if (event != null) recordCanceled("LivingDamageEvent", event.getEntity(), event.isCanceled());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event != null) recordCanceled("LivingDeathEvent", event.getEntity(), event.isCanceled());
    }
}
