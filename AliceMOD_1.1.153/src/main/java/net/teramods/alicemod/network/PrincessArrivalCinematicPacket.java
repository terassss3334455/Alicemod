package net.teramods.alicemod.network;

import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.NamelessEndCinematic;

import java.util.UUID;
import java.util.function.Supplier;

/** Server-authoritative one-shot summon-cinematic cue. */
public record PrincessArrivalCinematicPacket(UUID actorId, long logicalAge) {
    public PrincessArrivalCinematicPacket {
        actorId = actorId == null ? new UUID(0L, 0L) : actorId;
        logicalAge = Math.max(0L, Math.min(100_000L, logicalAge));
    }
    public static void encode(PrincessArrivalCinematicPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.actorId());
        buffer.writeVarLong(packet.logicalAge());
    }
    public static PrincessArrivalCinematicPacket decode(FriendlyByteBuf buffer) {
        return new PrincessArrivalCinematicPacket(buffer.readUUID(), buffer.readVarLong());
    }
    public static void handle(PrincessArrivalCinematicPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> NamelessEndCinematic.startFromServer(packet.actorId(), packet.logicalAge())));
        context.setPacketHandled(true);
    }
}
