package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.sovereign.DivineAegisService;

import java.util.function.Supplier;

public record DivineAegisActionPacket(Action action) {
    public enum Action { CAST_SKILL, CYCLE_SKILL }
    public static void encode(DivineAegisActionPacket packet, FriendlyByteBuf buffer) { buffer.writeEnum(packet.action); }
    public static DivineAegisActionPacket decode(FriendlyByteBuf buffer) { return new DivineAegisActionPacket(buffer.readEnum(Action.class)); }
    public static void handle(DivineAegisActionPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null || player.isRemoved() || packet.action == null) return;
            switch (packet.action) {
                case CAST_SKILL -> DivineAegisService.castSkill(player);
                case CYCLE_SKILL -> DivineAegisService.cycleSkill(player);
            }
        });
        context.setPacketHandled(true);
    }
}
