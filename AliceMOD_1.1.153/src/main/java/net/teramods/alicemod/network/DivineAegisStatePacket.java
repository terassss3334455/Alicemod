package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.ClientDivineAegisState;

import java.util.UUID;
import java.util.function.Supplier;

/** Server-authoritative visual state for the divine player form. */
public record DivineAegisStatePacket(UUID playerId, boolean active, int selectedSkill) {
    public static void encode(DivineAegisStatePacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.playerId);
        buffer.writeBoolean(packet.active);
        buffer.writeVarInt(packet.selectedSkill);
    }
    public static DivineAegisStatePacket decode(FriendlyByteBuf buffer) {
        return new DivineAegisStatePacket(buffer.readUUID(), buffer.readBoolean(), buffer.readVarInt());
    }
    public static void handle(DivineAegisStatePacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientDivineAegisState.set(packet.playerId, packet.active, packet.selectedSkill)));
        context.setPacketHandled(true);
    }
}
