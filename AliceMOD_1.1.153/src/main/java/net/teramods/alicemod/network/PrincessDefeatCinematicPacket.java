package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.NamelessPrincessDefeatCinematic;

import java.util.UUID;
import java.util.function.Supplier;

/** Server-authoritative visual cue for the independent Princess Actor's defeat sequence. */
public record PrincessDefeatCinematicPacket(UUID actorId, int durationTicks) {
    public PrincessDefeatCinematicPacket {
        actorId = actorId == null ? new UUID(0L, 0L) : actorId;
        durationTicks = Math.max(40, Math.min(600, durationTicks));
    }

    public static void encode(PrincessDefeatCinematicPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.actorId());
        buffer.writeVarInt(packet.durationTicks());
    }

    public static PrincessDefeatCinematicPacket decode(FriendlyByteBuf buffer) {
        return new PrincessDefeatCinematicPacket(buffer.readUUID(), buffer.readVarInt());
    }

    public static void handle(PrincessDefeatCinematicPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> NamelessPrincessDefeatCinematic.start(packet.actorId(), packet.durationTicks())));
        context.setPacketHandled(true);
    }
}
