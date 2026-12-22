package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkDirection;
import net.teramods.alicemod.client.SovereignHardReentryClient;
import net.teramods.alicemod.sovereign.SovereignReentryPresentation;

import java.util.function.Supplier;

/** Requests a same-save integrated-world rebuild on the singleplayer host client. */
public record SovereignHardReentryPacket(String saveId, int presentationId) {
    public SovereignHardReentryPacket(String saveId) {
        this(saveId, SovereignReentryPresentation.GENERIC.networkId());
    }

    public SovereignHardReentryPacket {
        saveId = saveId == null ? "" : saveId.trim();
        if (saveId.length() > 256) saveId = saveId.substring(0, 256);
        presentationId = SovereignReentryPresentation.fromNetworkId(presentationId).networkId();
    }

    public static void encode(SovereignHardReentryPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUtf(packet.saveId(), 256);
        buffer.writeVarInt(packet.presentationId());
    }

    public static SovereignHardReentryPacket decode(FriendlyByteBuf buffer) {
        return new SovereignHardReentryPacket(buffer.readUtf(256), buffer.readVarInt());
    }

    public static void handle(SovereignHardReentryPacket packet,
                              Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        if (context.getDirection() != NetworkDirection.PLAY_TO_CLIENT) {
            context.setPacketHandled(true);
            return;
        }
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> SovereignHardReentryClient.request(packet.saveId(), packet.presentationId())));
        context.setPacketHandled(true);
    }
}
