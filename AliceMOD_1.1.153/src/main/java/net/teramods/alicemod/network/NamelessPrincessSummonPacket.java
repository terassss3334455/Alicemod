package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.sovereign.NamelessPrincessSummonService;

import java.util.function.Supplier;

/** Empty client intent. The server derives the player, level, position and permissions itself. */
public final class NamelessPrincessSummonPacket {
    public NamelessPrincessSummonPacket() { }

    public static void encode(NamelessPrincessSummonPacket packet, FriendlyByteBuf buffer) {
        // No client-controlled fields are accepted.
    }

    public static NamelessPrincessSummonPacket decode(FriendlyByteBuf buffer) {
        return new NamelessPrincessSummonPacket();
    }

    public static void handle(NamelessPrincessSummonPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender != null) NamelessPrincessSummonService.request(sender);
        });
        context.setPacketHandled(true);
    }
}
