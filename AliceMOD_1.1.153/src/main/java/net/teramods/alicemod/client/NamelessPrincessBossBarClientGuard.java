package net.teramods.alicemod.client;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

/** Keeps the Princess' own boss-bar overlay visible if another client listener cancels it. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class NamelessPrincessBossBarClientGuard {
    private NamelessPrincessBossBarClientGuard() { }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void preservePrincessBossBar(CustomizeGuiOverlayEvent.BossEventProgress event) {
        Component name = event.getBossEvent().getName();
        if (name.getContents() instanceof TranslatableContents translated
                && "boss.alicemod.nameless_princess".equals(translated.getKey())
                && event.isCancelable() && event.isCanceled()) {
            event.setCanceled(false);
        }
    }
}
