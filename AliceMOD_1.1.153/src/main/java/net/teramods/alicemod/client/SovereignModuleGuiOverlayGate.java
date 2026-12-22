package net.teramods.alicemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.sovereign.actor.SovereignActorIngressGate;

/**
 * During Divine Aegis, suppress only foreign MOD overlay providers.
 * Vanilla and Forge overlays are always retained. The Nameless End cinematic remains
 * the sole state that intentionally hides the entire HUD while its cutscene is active.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class SovereignModuleGuiOverlayGate {
    private SovereignModuleGuiOverlayGate() { }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeOverlay(RenderGuiOverlayEvent.Pre event) {
        if (event == null || event.getOverlay() == null) return;

        if (NamelessEndCinematic.isPresentationActive()) {
            event.setCanceled(true);
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !ClientDivineAegisState.isActive(mc.player.getUUID())) return;
        if (shouldBlockOverlay(event.getOverlay().id(), event.getOverlay().overlay().getClass())) {
            event.setCanceled(true);
        }
    }

    /** Public for the legacy ClientForgeEvents hook; vanilla and Forge namespaces always pass. */
    public static boolean shouldBlockOverlay(ResourceLocation id, Class<?> implementation) {
        if (id == null) return false;
        String namespace = id.getNamespace();
        if ("minecraft".equals(namespace) || "forge".equals(namespace)) return false;
        if (AliceMOD.MODID.equals(namespace))
            return implementation == null || !SovereignActorIngressGate.isAliceModClass(implementation);
        return true;
    }
}
