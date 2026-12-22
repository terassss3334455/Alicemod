package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.sovereign.DivineAegisService;

import java.util.function.Supplier;

public record ToggleDivineAegisPacket() {
    public static void encode(ToggleDivineAegisPacket packet, FriendlyByteBuf buffer) { }
    public static ToggleDivineAegisPacket decode(FriendlyByteBuf buffer) { return new ToggleDivineAegisPacket(); }
    public static void handle(ToggleDivineAegisPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null && !player.isRemoved()) DivineAegisService.toggle(player);
        });
        context.setPacketHandled(true);
    }
}
