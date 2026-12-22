package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.SovereignAegisGaugeOverlay;

import java.util.function.Supplier;

/** Server-owned, player-specific chestplate gauge display state. */
public record SovereignAegisGaugePacket(int gauge, boolean visible) {
    public SovereignAegisGaugePacket {
        gauge = Math.max(0, Math.min(1_000, gauge));
    }

    public static void encode(SovereignAegisGaugePacket packet, FriendlyByteBuf buffer) {
        buffer.writeVarInt(packet.gauge());
        buffer.writeBoolean(packet.visible());
    }

    public static SovereignAegisGaugePacket decode(FriendlyByteBuf buffer) {
        return new SovereignAegisGaugePacket(buffer.readVarInt(), buffer.readBoolean());
    }

    public static void handle(SovereignAegisGaugePacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> SovereignAegisGaugeOverlay.update(packet.gauge(), packet.visible())));
        context.setPacketHandled(true);
    }
}
