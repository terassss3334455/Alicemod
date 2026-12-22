package net.teramods.alicemod.sovereign.blade;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.teramods.alicemod.item.SovereignBladeTrialSwordItem;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

/** Dedicated-server-safe lifecycle hooks for the independent blade trial. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignBladeTrialEvents {
    private SovereignBladeTrialEvents() {}

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            SovereignBladeTrialService.tick(event.getServer());
        }
    }

    @SubscribeEvent
    public static void cancelVanillaEntityAttackInTrialMode(AttackEntityEvent event) {
        // This is only a server-side guard against accidental vanilla damage. It is not an
        // attack trigger; the actual trial attack starts from the client intent packet above.
        if (event.getEntity() instanceof ServerPlayer player
                && player.getMainHandItem().getItem() instanceof SovereignBladeTrialSwordItem) {
            event.setCanceled(true);
        }
    }


    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void blockExternalDamageToSwordTombstones(LivingAttackEvent event) {
        if (event != null && SovereignBladeTrialService.blocksExternalDamage(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void blockExternalHurtToSwordTombstones(LivingHurtEvent event) {
        if (event != null && SovereignBladeTrialService.blocksExternalDamage(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void blockExternalDamageStageToSwordTombstones(LivingDamageEvent event) {
        if (event != null && SovereignBladeTrialService.blocksExternalDamage(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            SovereignBladeTrialService.clearPlayer(player.getUUID());
        }
    }
}
