package net.teramods.alicemod.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.NamelessPrincessSummonNetwork;
/**
 * Independent client intent for Princess summoning. The key is polled from the
 * direct Minecraft tick Mixin and sends AliceMOD's own server packet, bypassing
 * Brigadier and Forge spawn/command event registration.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class NamelessPrincessSummonKeybind {
    public static final KeyMapping SUMMON = new KeyMapping(
            "key.alicemod.summon_nameless_princess",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_K,
            "key.categories.alicemod");

    private NamelessPrincessSummonKeybind() { }

    @SubscribeEvent
    public static void registerKeyMapping(RegisterKeyMappingsEvent event) {
        event.register(SUMMON);
    }

    public static void tick(Minecraft minecraft) {
        if (minecraft == null) return;
        while (SUMMON.consumeClick()) {
            if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) continue;
            if (!minecraft.player.isCreative()) {
                minecraft.player.displayClientMessage(
                        Component.translatable("message.alicemod.nameless_creative_only"), true);
                continue;
            }
            try {
                NamelessPrincessSummonNetwork.sendToServer();
            } catch (RuntimeException | LinkageError failure) {
                AliceMOD.LOGGER.error("[PRINCESS_SUMMON] dedicated summon request could not be sent", failure);
                minecraft.player.displayClientMessage(
                        Component.translatable("message.alicemod.nameless_runtime_failed"), true);
            }
        }
    }
}
