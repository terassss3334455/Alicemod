package net.teramods.alicemod.companion.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.lwjgl.glfw.GLFW;

/** Default Princess summon key now belongs to the independent Companion JAR. */
public final class CompanionKeyMappings {
    static final KeyMapping SUMMON_PRINCESS = new KeyMapping(
            "key.alicemod_companion.summon_nameless_princess",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.alicemod");

    private CompanionKeyMappings() { }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(SUMMON_PRINCESS);
    }
}
