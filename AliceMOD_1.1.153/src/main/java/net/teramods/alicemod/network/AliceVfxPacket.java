package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.AliceVfxRenderer;
import net.teramods.alicemod.uecs.UECS;
import net.minecraft.client.Minecraft;

import java.util.function.Supplier;

/** Small, server-authored cue for the client-side 3D VFX renderer. */
public record AliceVfxPacket(int type, double x, double y, double z,
                             double endX, double endY, double endZ,
                             float scale, float rotation, int seed) {
    public static void encode(AliceVfxPacket packet, FriendlyByteBuf buffer) {
        buffer.writeByte(packet.type);
        buffer.writeDouble(packet.x); buffer.writeDouble(packet.y); buffer.writeDouble(packet.z);
        buffer.writeDouble(packet.endX); buffer.writeDouble(packet.endY); buffer.writeDouble(packet.endZ);
        buffer.writeFloat(packet.scale); buffer.writeFloat(packet.rotation); buffer.writeInt(packet.seed);
    }

    public static AliceVfxPacket decode(FriendlyByteBuf buffer) {
        return new AliceVfxPacket(buffer.readUnsignedByte(),
                buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
                buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
                buffer.readFloat(), buffer.readFloat(), buffer.readInt());
    }

    public static void handle(AliceVfxPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
            long tick = Minecraft.getInstance().level == null ? 0L : Minecraft.getInstance().level.getGameTime();
            UECS.observeNetworkActivity("AliceVfxPacket", "SERVER_TO_CLIENT_RECEIVED", tick);
            AliceVfxRenderer.enqueue(packet.type, packet.x, packet.y, packet.z,
                    packet.endX, packet.endY, packet.endZ, packet.scale, packet.rotation, packet.seed);
        }));
        context.setPacketHandled(true);
    }
}
