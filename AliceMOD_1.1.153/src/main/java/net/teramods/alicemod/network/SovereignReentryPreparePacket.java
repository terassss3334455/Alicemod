package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkDirection;
import net.teramods.alicemod.client.SovereignHardReentryClient;
import net.teramods.alicemod.sovereign.SovereignReentryPresentation;

import java.util.function.Supplier;

/** Opens the themed reconstruction screen without unloading the active world. */
public record SovereignReentryPreparePacket(String saveId, int presentationId) {
    public SovereignReentryPreparePacket {
        saveId = saveId == null ? "" : saveId.trim();
        if (saveId.length() > 256) saveId = saveId.substring(0, 256);
        presentationId = SovereignReentryPresentation.fromNetworkId(presentationId).networkId();
    }

    public static void encode(SovereignReentryPreparePacket packet, FriendlyByteBuf buffer) {
        buffer.writeUtf(packet.saveId(), 256);
        buffer.writeVarInt(packet.presentationId());
    }

    public static SovereignReentryPreparePacket decode(FriendlyByteBuf buffer) {
        return new SovereignReentryPreparePacket(buffer.readUtf(256), buffer.readVarInt());
    }

    public static void handle(SovereignReentryPreparePacket packet,
                              Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        if (context.getDirection() != NetworkDirection.PLAY_TO_CLIENT) {
            context.setPacketHandled(true);
            return;
        }
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> SovereignHardReentryClient.prepare(packet.saveId(), packet.presentationId())));
        context.setPacketHandled(true);
    }
}
