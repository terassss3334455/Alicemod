package net.teramods.alicemod.sovereign;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingExperienceDropEvent;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

/** Optional Forge-event fast path; core protection is independently enforced by Minecraft mixins. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NamelessAegisEvents {
    private NamelessAegisEvents() { }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        SovereignPrincessDropPolicy.markVictimIfPrincessKilled(entity, event.getSource());
        if (!NamelessAegisProtection.isDeathProtected(entity)) return;
        event.setCanceled(true);
        if (!Float.isFinite(entity.getHealth()) || entity.getHealth() <= 0.0F) entity.setHealth(1.0F);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onDeathDrops(LivingDropsEvent event) {
        if (SovereignPrincessDropPolicy.suppressesDrops(event.getEntity())) {
            event.getDrops().clear();
            event.setCanceled(true);
            return;
        }
        if (!NamelessAegisProtection.isDeathProtected(event.getEntity())) return;
        event.getDrops().clear();
        event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onPrincessExperienceDrop(LivingExperienceDropEvent event) {
        if (SovereignPrincessDropPolicy.suppressesDrops(event.getEntity())) {
            event.setDroppedExperience(0);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onKnockback(LivingKnockBackEvent event) {
        if (NamelessAegisProtection.isSessionProtected(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void maintainProtection(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.player.level().isClientSide
                || !NamelessAegisProtection.isSessionProtected(event.player)) return;
        Player player = event.player;
        if (NamelessAegisProtection.isDeathProtected(player)
                && (!Float.isFinite(player.getHealth()) || player.getHealth() <= 0.0F)) {
            // Preserve the intended owned-attack semantics: non-lethal damage is real.
            // Only repair a lethal/corrupt health value; do not heal to max or grant
            // blanket absorption, fire immunity, or fall-damage immunity.
            player.setHealth(1.0F);
        }
        if (player.getTicksFrozen() > 0) player.setTicksFrozen(0);
        for (var effect : java.util.List.copyOf(player.getActiveEffects())) {
            if (effect.getEffect().getCategory() == MobEffectCategory.HARMFUL) player.removeEffect(effect.getEffect());
        }
    }
}
