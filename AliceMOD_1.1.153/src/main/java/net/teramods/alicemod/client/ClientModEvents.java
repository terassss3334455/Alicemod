package net.teramods.alicemod.client;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterParticleProvidersEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.teramods.alicemod.client.vfx.VfxShaderLibrary;
import net.teramods.alicemod.client.vfx.VfxDefinitionManager;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.AliceEnergyBolt;
import net.teramods.alicemod.particle.AliceParticleTypes;

@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientModEvents {
    private ClientModEvents() {}
    @SubscribeEvent public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(AliceMOD.ALICE.get(), AliceRenderer::new);
        event.registerEntityRenderer(AliceMOD.ENERGY_BOLT.get(), AliceEnergyBoltRenderer::new);
        event.registerEntityRenderer(AliceMOD.GRAVE.get(), AliceGraveRenderer::new);
        event.registerEntityRenderer(AliceMOD.BINAH.get(), BinahRenderer::new);
        // Preserve renderers for the pre-existing Boss Alice, avatar controller and EX railgun.
        event.registerEntityRenderer(AliceMOD.ALICE_BOSS.get(), AliceBossRenderer::new);
        event.registerEntityRenderer(AliceMOD.ALICE_AVATAR.get(), AliceAvatarRenderer::new);
        event.registerEntityRenderer(AliceMOD.ALICE_ULTIMATE_RAILGUN.get(), AliceUltimateRailgunRenderer::new);
        event.registerEntityRenderer(AliceMOD.NAMELESS_PRINCESS.get(), NamelessPrincessRenderer::new);
        event.registerEntityRenderer(AliceMOD.RECONSTRUCTED_KIN.get(), ReconstructedKinRenderer::new);
        event.registerEntityRenderer(AliceMOD.PRINCESS_PROJECTILE.get(), PrincessProjectileRenderer::new);
        event.registerEntityRenderer(AliceMOD.PRINCESS_BLOCK_SHARD.get(), PrincessBlockShardRenderer::new);
    }
    @SubscribeEvent public static void clientSetup(FMLClientSetupEvent event) {
        // MenuScreens is not thread-safe; register it on the client main thread.
        event.enqueueWork(() -> MenuScreens.register(AliceMOD.TABLET_MENU.get(), AliceTabletScreen::new));
    }
    @SubscribeEvent public static void registerShaders(RegisterShadersEvent event) {
        VfxShaderLibrary.register(event);
    }
    @SubscribeEvent public static void registerVfxReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(VfxDefinitionManager.INSTANCE);
    }
    @SubscribeEvent public static void registerParticles(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(AliceParticleTypes.BLUE_ARC.get(), AliceGlowParticle.BlueProvider::new);
        event.registerSpriteSet(AliceParticleTypes.BLUE_AURA.get(), AliceGlowParticle.BlueProvider::new);
        event.registerSpriteSet(AliceParticleTypes.CHARGE_SPARK.get(), AliceGlowParticle.BlueProvider::new);
        event.registerSpecial(AliceParticleTypes.NAMELESS_PRINCESS_MODEL.get(), new NamelessPrincessModelParticle.Provider());
        event.registerSpriteSet(AliceParticleTypes.VIOLET_ARC.get(), AliceGlowParticle.VioletProvider::new);
        event.registerSpriteSet(AliceParticleTypes.ORANGE_AURA.get(), AliceGlowParticle.OrangeProvider::new);
    }
}
