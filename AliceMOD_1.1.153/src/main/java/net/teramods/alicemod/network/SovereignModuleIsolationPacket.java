package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.ClientSovereignIsolation;

import java.util.function.Supplier;

/** Client replica of one explicitly selected module/JAR tombstone. */
public record SovereignModuleIsolationPacket(String sourceJar, String namespace) {
    public SovereignModuleIsolationPacket {
        sourceJar = sourceJar == null ? "" : sourceJar;
        namespace = namespace == null ? "" : namespace;
    }

    public static void encode(SovereignModuleIsolationPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUtf(packet.sourceJar(), 4096);
        buffer.writeUtf(packet.namespace(), 256);
    }

    public static SovereignModuleIsolationPacket decode(FriendlyByteBuf buffer) {
        return new SovereignModuleIsolationPacket(buffer.readUtf(4096), buffer.readUtf(256));
    }

    public static void handle(SovereignModuleIsolationPacket packet,
                              Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> ClientSovereignIsolation.acceptModule(packet.sourceJar(), packet.namespace()));
        context.setPacketHandled(true);
    }
}
