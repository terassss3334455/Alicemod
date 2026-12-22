package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.SovereignEntityRemovalClient;

import java.util.UUID;
import java.util.function.Supplier;

/** Exact-instance client removal with a monotonic state version and optional Attack ID. */
public record SovereignEntityRemovalPacket(int entityId, UUID entityUuid, String dimension,
                                           long stateVersion, UUID attackId) {
    public SovereignEntityRemovalPacket {
        entityUuid = entityUuid == null ? new UUID(0L, 0L) : entityUuid;
        dimension = dimension == null ? "" : dimension.trim();
        if (dimension.length() > 128) dimension = dimension.substring(0, 128);
        stateVersion = Math.max(0L, stateVersion);
    }

    public static void encode(SovereignEntityRemovalPacket packet, FriendlyByteBuf buffer) {
        buffer.writeVarInt(packet.entityId());
        buffer.writeUUID(packet.entityUuid());
        buffer.writeUtf(packet.dimension(), 128);
        buffer.writeLong(packet.stateVersion());
        buffer.writeBoolean(packet.attackId() != null);
        if (packet.attackId() != null) buffer.writeUUID(packet.attackId());
    }

    public static SovereignEntityRemovalPacket decode(FriendlyByteBuf buffer) {
        int entityId = buffer.readVarInt();
        UUID entityUuid = buffer.readUUID();
        String dimension = buffer.readUtf(128);
        long stateVersion = buffer.readLong();
        UUID attackId = buffer.readBoolean() ? buffer.readUUID() : null;
        return new SovereignEntityRemovalPacket(entityId, entityUuid, dimension, stateVersion, attackId);
    }

    public static void handle(SovereignEntityRemovalPacket packet,
                              Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> SovereignEntityRemovalClient.apply(packet)));
        context.setPacketHandled(true);
    }
}
