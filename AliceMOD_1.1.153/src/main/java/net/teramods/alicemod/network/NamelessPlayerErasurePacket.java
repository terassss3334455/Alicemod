package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.NamelessPlayerErasureOverlay;

import java.util.UUID;
import java.util.function.Supplier;

/** Target-only visual cue for the Princess' five-second player erasure sequence. */
public record NamelessPlayerErasurePacket(UUID attackId, int durationTicks) {
    public NamelessPlayerErasurePacket {
        attackId = attackId == null ? new UUID(0L, 0L) : attackId;
        durationTicks = Math.max(20, Math.min(200, durationTicks));
    }

    public static void encode(NamelessPlayerErasurePacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.attackId());
        buffer.writeVarInt(packet.durationTicks());
    }

    public static NamelessPlayerErasurePacket decode(FriendlyByteBuf buffer) {
        return new NamelessPlayerErasurePacket(buffer.readUUID(), buffer.readVarInt());
    }

    public static void handle(NamelessPlayerErasurePacket packet,
                              Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> NamelessPlayerErasureOverlay.start(packet.attackId(), packet.durationTicks())));
        context.setPacketHandled(true);
    }
}
