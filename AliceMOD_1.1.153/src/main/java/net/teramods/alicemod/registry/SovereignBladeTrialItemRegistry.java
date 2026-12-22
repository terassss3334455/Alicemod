package net.teramods.alicemod.registry;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.item.SovereignBladeTrialSwordItem;

/** Registers the prototype as its own real item, separate from the existing Nameless Sovereign Blade. */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SovereignBladeTrialItemRegistry {
    public static final String REGISTRY_NAME = "sovereign_blade_trial";
    private static Item trialSword;

    private SovereignBladeTrialItemRegistry() {}

    @SubscribeEvent
    public static void registerItems(RegisterEvent event) {
        event.register(ForgeRegistries.Keys.ITEMS, helper -> {
            Item item = new SovereignBladeTrialSwordItem(new Item.Properties()
                    .stacksTo(1)
                    .fireResistant());
            helper.register(new ResourceLocation(AliceMOD.MODID, REGISTRY_NAME), item);
            trialSword = item;
        });
    }

    @SubscribeEvent
    public static void addToCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(CreativeModeTabs.COMBAT) && trialSword != null) {
            event.accept(() -> trialSword);
        }
    }

}
