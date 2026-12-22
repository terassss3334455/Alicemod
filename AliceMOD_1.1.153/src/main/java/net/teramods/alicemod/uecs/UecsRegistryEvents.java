package net.teramods.alicemod.uecs;

import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.teramods.alicemod.AliceMOD;

/** One-shot registry inventory; it does not enumerate registries on each server tick. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class UecsRegistryEvents {
    private UecsRegistryEvents() { }

    @SubscribeEvent
    public static void onLoadComplete(FMLLoadCompleteEvent event) {
        try {
            UECS.observeSubsystem("registry:forge-items", "net.minecraftforge.registries.ForgeRegistries.ITEMS",
                    "global", 0L, "registered values=" + ForgeRegistries.ITEMS.getValues().size());
            UECS.observeSubsystem("registry:forge-blocks", "net.minecraftforge.registries.ForgeRegistries.BLOCKS",
                    "global", 0L, "registered values=" + ForgeRegistries.BLOCKS.getValues().size());
            UECS.observeSubsystem("registry:forge-entity-types", "net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES",
                    "global", 0L, "registered values=" + ForgeRegistries.ENTITY_TYPES.getValues().size());
            UECS.observeSubsystem("registry:forge-block-entity-types", "net.minecraftforge.registries.ForgeRegistries.BLOCK_ENTITY_TYPES",
                    "global", 0L, "registered values=" + ForgeRegistries.BLOCK_ENTITY_TYPES.getValues().size());
        } catch (Throwable ignored) {
            // Registry census is diagnostic only; a version-specific registry issue must not abort MOD loading.
        }
    }
}
