package net.teramods.alicemod.uecs;

import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;

/** Client-only sampled render observations; default NORMAL mode does not record every frame. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class UecsClientEvents {
    private UecsClientEvents() { }

    @SubscribeEvent
    public static void onLivingRender(RenderLivingEvent.Pre<?, ?> event) {
        if (!UECS.isEnabled() || event == null || event.getEntity() == null) return;
        var entity = event.getEntity();
        long tick = entity.level() == null ? 0L : entity.level().getGameTime();
        UECS.observeRenderedEntity(entity, tick);
    }

    @SubscribeEvent
    public static void onOverlayPre(RenderGuiOverlayEvent.Pre event) {
        if (event == null) return;
        if (net.teramods.alicemod.client.ClientSovereignIsolation.suppressOverlay(event.getOverlay().id(), event.getOverlay())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onOverlayRender(RenderGuiOverlayEvent.Post event) {
        if (!UECS.isEnabled() || event == null || Minecraft.getInstance().level == null) return;
        String overlayId = event.getOverlay().id().toString();
        long tick = Minecraft.getInstance().level.getGameTime();
        UECS.observeHudRender(overlayId, tick);
        if ("minecraft:boss_health".equals(overlayId)) UECS.observeBossBarOverlayRendered(tick);
    }
}
