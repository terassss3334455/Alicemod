package net.teramods.alicemod.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;
import net.teramods.alicemod.AliceMOD;

import java.util.Optional;

/**
 * Dedicated protocol channel for the Nameless Princess' private summon intent.
 * It is registered independently from the general AliceMOD gameplay channel.
 */
public final class NamelessPrincessSummonNetwork {
    private static final String PROTOCOL = "1";
    private static final int SUMMON_REQUEST_ID = 0;
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(AliceMOD.MODID, "princess_summon"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
    private static volatile boolean registered;

    private NamelessPrincessSummonNetwork() { }

    public static synchronized void register() {
        if (registered) return;
        CHANNEL.registerMessage(SUMMON_REQUEST_ID, NamelessPrincessSummonPacket.class,
                NamelessPrincessSummonPacket::encode, NamelessPrincessSummonPacket::decode,
                NamelessPrincessSummonPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        registered = true;
        AliceMOD.LOGGER.info("[PRINCESS_SUMMON] dedicated request channel registered");
    }

    public static void sendToServer() {
        if (!registered) {
            throw new IllegalStateException("Nameless Princess summon channel is not registered");
        }
        CHANNEL.sendToServer(new NamelessPrincessSummonPacket());
    }
}
