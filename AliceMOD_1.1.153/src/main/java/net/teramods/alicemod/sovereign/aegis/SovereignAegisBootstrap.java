package net.teramods.alicemod.sovereign.aegis;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.teramods.alicemod.AliceMOD;

/** Initializes Java-side AEGIS during the normal Forge mod lifecycle, before any world is opened. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SovereignAegisBootstrap {
    private SovereignAegisBootstrap() { }

    @SubscribeEvent
    public static void onCommonSetup(FMLCommonSetupEvent event) {
        // Pure Java integrity/runtime setup and optional native loading are safe here.
        // World and Actor reconciliation is deferred to ServerAboutToStart on the server thread.
        SovereignAegisEngine.initializeEarly();
    }
}
