package net.teramods.alicemod.runtime;

import net.teramods.alicemod.AliceMOD;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;

/** Marks the point at which Forge has accepted and begun setting up AliceMOD. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class AliceRuntimeModEvents {
    private AliceRuntimeModEvents() { }

    @SubscribeEvent
    public static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(AliceRuntime::markModInitialized);
    }
}
