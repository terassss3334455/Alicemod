package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.api.distmarker.Dist;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.item.SovereignBladeTrialSwordItem;
import net.teramods.alicemod.network.NetworkHandler;

/**
 * Replaces the vanilla left-click target-hit trigger only while the new trial sword is held.
 * The server receives a target-free intent and performs its own ray query.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignBladeTrialInputEvents {
    private SovereignBladeTrialInputEvents() {}

    @SubscribeEvent
    public static void onInteractionKey(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) return;
        ItemStack held = minecraft.player.getMainHandItem();
        if (!(held.getItem() instanceof SovereignBladeTrialSwordItem)) return;

        // All three trial modes suppress the vanilla sword path. The server checks the
        // authoritative stack mode and only accepts this intent in ray-sweep mode.
        event.setCanceled(true);
        minecraft.player.swing(InteractionHand.MAIN_HAND);
        NetworkHandler.attackSovereignBladeTrial();
    }
}
