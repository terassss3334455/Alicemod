package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.ClientAliceState;

import java.util.UUID;
import java.util.function.Supplier;

/** Informs clients which player UUIDs currently use the Alice avatar rendering. */
public record AliceTransformPacket(UUID playerId, boolean active) {
    public static void encode(AliceTransformPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.playerId);
        buffer.writeBoolean(packet.active);
    }

    public static AliceTransformPacket decode(FriendlyByteBuf buffer) {
        return new AliceTransformPacket(buffer.readUUID(), buffer.readBoolean());
    }

    public static void handle(AliceTransformPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientAliceState.setTransformed(packet.playerId, packet.active)));
        context.setPacketHandled(true);
    }
}
