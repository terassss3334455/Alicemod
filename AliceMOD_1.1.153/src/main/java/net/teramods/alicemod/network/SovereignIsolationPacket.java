package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.ClientSovereignIsolation;

import java.util.UUID;
import java.util.function.Supplier;

/** Exact erased-instance metadata; type, class, namespace and JAR are diagnostic only. */
public record SovereignIsolationPacket(UUID targetId, String identityToken, String entityType,
                                       String className, String namespace, String sourceJar) {
    public static void encode(SovereignIsolationPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.targetId);
        buffer.writeUtf(packet.identityToken, 128);
        buffer.writeUtf(packet.entityType, 512);
        buffer.writeUtf(packet.className, 2048);
        buffer.writeUtf(packet.namespace, 128);
        buffer.writeUtf(packet.sourceJar, 2048);
    }

    public static SovereignIsolationPacket decode(FriendlyByteBuf buffer) {
        return new SovereignIsolationPacket(buffer.readUUID(), buffer.readUtf(128), buffer.readUtf(512),
                buffer.readUtf(2048), buffer.readUtf(128), buffer.readUtf(2048));
    }

    public static void handle(SovereignIsolationPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientSovereignIsolation.accept(packet)));
        context.setPacketHandled(true);
    }
}
