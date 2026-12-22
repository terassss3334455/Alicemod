package net.teramods.alicemod;

import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.entity.AliceEntity;
import net.teramods.alicemod.entity.AliceBossEntity;
import net.teramods.alicemod.entity.BinahEntity;
import net.teramods.alicemod.entity.ReconstructedKinEntity;

@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ServerModEvents {
    private ServerModEvents() {}
    @SubscribeEvent public static void attributes(EntityAttributeCreationEvent event) {
        event.put(AliceMOD.ALICE.get(), AliceEntity.createAttributes().build());
        event.put(AliceMOD.ALICE_BOSS.get(), AliceBossEntity.createBossAttributes().build());
        event.put(AliceMOD.BINAH.get(), BinahEntity.createAttributes().build());
        event.put(AliceMOD.RECONSTRUCTED_KIN.get(), ReconstructedKinEntity.createAttributes().build());
    }
}
