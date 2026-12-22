package net.teramods.alicemod.registry;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.RegisterEvent;

/** Registry entry for AliceMOD's original looping Nameless End ritual soundtrack. */
@Mod.EventBusSubscriber(modid = "alicemod", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class NamelessEndSounds {
    public static final ResourceLocation RITUAL_ID = new ResourceLocation("alicemod", "nameless_end_ritual");

    private NamelessEndSounds() { }

    @SubscribeEvent
    public static void registerSounds(RegisterEvent event) {
        event.register(Registries.SOUND_EVENT, helper -> helper.register(
                RITUAL_ID, SoundEvent.createVariableRangeEvent(RITUAL_ID)));
    }
}
