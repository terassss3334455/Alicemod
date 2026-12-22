package net.teramods.alicemod.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.network.AliceActionPacket;
import net.teramods.alicemod.network.NetworkHandler;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class AliceKeybinds {
    public static final KeyMapping EX_SKILL = new KeyMapping("key.alicemod.avatar_ex",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, "key.categories.alicemod");
    public static final KeyMapping RANGED_ATTACK = new KeyMapping("key.alicemod.avatar_ranged",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, "key.categories.alicemod");
    public static final KeyMapping SOVEREIGN_BLADE_MODE = new KeyMapping("key.alicemod.sovereign_blade_mode",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, "key.categories.alicemod");
    public static final KeyMapping DIVINE_AEGIS_TOGGLE = new KeyMapping("key.alicemod.divine_aegis_toggle",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, "key.categories.alicemod");

    private AliceKeybinds() {}

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(EX_SKILL);
        event.register(RANGED_ATTACK);
        event.register(SOVEREIGN_BLADE_MODE);
        event.register(DIVINE_AEGIS_TOGGLE);
    }

    @Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    public static final class ClientEvents {
        private ClientEvents() {}

        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) return;
            while (SOVEREIGN_BLADE_MODE.consumeClick()) {
                boolean holdingBlade = minecraft.player.getMainHandItem().getItem()
                        instanceof net.teramods.alicemod.item.NamelessSovereignBladeItem
                        || minecraft.player.getOffhandItem().getItem()
                        instanceof net.teramods.alicemod.item.NamelessSovereignBladeItem
                        || minecraft.player.getMainHandItem().getItem()
                        instanceof net.teramods.alicemod.item.DigitalSeveranceBladeItem
                        || minecraft.player.getOffhandItem().getItem()
                        instanceof net.teramods.alicemod.item.DigitalSeveranceBladeItem
                        || minecraft.player.getMainHandItem().getItem()
                        instanceof net.teramods.alicemod.item.SovereignBladeTrialSwordItem
                        || minecraft.player.getOffhandItem().getItem()
                        instanceof net.teramods.alicemod.item.SovereignBladeTrialSwordItem;
                if (holdingBlade) NetworkHandler.toggleSovereignBladeMode();
            }
            while (DIVINE_AEGIS_TOGGLE.consumeClick()) NetworkHandler.toggleDivineAegis();
            if (ClientDivineAegisState.isActive(minecraft.player.getUUID())) {
                while (EX_SKILL.consumeClick()) NetworkHandler.sendDivineAegisAction(
                        net.teramods.alicemod.network.DivineAegisActionPacket.Action.CAST_SKILL);
                while (RANGED_ATTACK.consumeClick()) NetworkHandler.sendDivineAegisAction(
                        net.teramods.alicemod.network.DivineAegisActionPacket.Action.CYCLE_SKILL);
                return;
            }
            if (!ClientAliceState.isTransformed(minecraft.player.getUUID())) return;
            while (EX_SKILL.consumeClick()) NetworkHandler.sendToServer(AliceActionPacket.Action.AVATAR_EX);
            while (RANGED_ATTACK.consumeClick()) NetworkHandler.sendToServer(AliceActionPacket.Action.AVATAR_RANGED);
        }
    }
}
