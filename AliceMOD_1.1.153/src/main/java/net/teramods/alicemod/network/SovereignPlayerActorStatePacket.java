package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.client.ClientSovereignPlayerActorState;
import net.teramods.alicemod.sovereign.actor.SovereignPlayerActorRuntime;

import java.util.UUID;
import java.util.function.Supplier;

/** Server-owned player Actor state plus the minimal data needed to draw a non-world remote proxy. */
public record SovereignPlayerActorStatePacket(
        UUID playerId, String playerName, String dimension,
        double x, double y, double z,
        double velocityX, double velocityY, double velocityZ,
        float yaw, float pitch,
        boolean divineMode, boolean vitalitySuppressed,
        boolean flying, boolean sprinting, boolean sneaking,
        boolean online, ItemStack mainHand, ItemStack offHand,
        ItemStack head, ItemStack chest, ItemStack legs, ItemStack feet,
        long logicalTick, long lastActionTick, String lastAction) {

    public static SovereignPlayerActorStatePacket from(SovereignPlayerActorRuntime.Snapshot state,
                                                         ServerPlayer player) {
        return new SovereignPlayerActorStatePacket(state.playerId(),
                player == null ? "" : player.getGameProfile().getName(), state.dimension(),
                state.x(), state.y(), state.z(), state.velocityX(), state.velocityY(), state.velocityZ(),
                state.yaw(), state.pitch(), state.divineMode(), state.vitalitySuppressed(),
                state.flying(), state.sprinting(), state.sneaking(), state.online(),
                player == null ? ItemStack.EMPTY : player.getMainHandItem().copy(),
                player == null ? ItemStack.EMPTY : player.getOffhandItem().copy(),
                player == null ? ItemStack.EMPTY : player.getItemBySlot(EquipmentSlot.HEAD).copy(),
                player == null ? ItemStack.EMPTY : player.getItemBySlot(EquipmentSlot.CHEST).copy(),
                player == null ? ItemStack.EMPTY : player.getItemBySlot(EquipmentSlot.LEGS).copy(),
                player == null ? ItemStack.EMPTY : player.getItemBySlot(EquipmentSlot.FEET).copy(),
                state.logicalTick(), state.lastActionTick(), state.lastAction());
    }

    public static void encode(SovereignPlayerActorStatePacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.playerId);
        buffer.writeUtf(packet.playerName == null ? "" : packet.playerName, 32);
        buffer.writeUtf(packet.dimension, 128);
        buffer.writeDouble(packet.x); buffer.writeDouble(packet.y); buffer.writeDouble(packet.z);
        buffer.writeDouble(packet.velocityX); buffer.writeDouble(packet.velocityY); buffer.writeDouble(packet.velocityZ);
        buffer.writeFloat(packet.yaw); buffer.writeFloat(packet.pitch);
        buffer.writeBoolean(packet.divineMode); buffer.writeBoolean(packet.vitalitySuppressed);
        buffer.writeBoolean(packet.flying); buffer.writeBoolean(packet.sprinting); buffer.writeBoolean(packet.sneaking);
        buffer.writeBoolean(packet.online);
        buffer.writeItem(packet.mainHand == null ? ItemStack.EMPTY : packet.mainHand);
        buffer.writeItem(packet.offHand == null ? ItemStack.EMPTY : packet.offHand);
        buffer.writeItem(packet.head == null ? ItemStack.EMPTY : packet.head);
        buffer.writeItem(packet.chest == null ? ItemStack.EMPTY : packet.chest);
        buffer.writeItem(packet.legs == null ? ItemStack.EMPTY : packet.legs);
        buffer.writeItem(packet.feet == null ? ItemStack.EMPTY : packet.feet);
        buffer.writeVarLong(packet.logicalTick);
        buffer.writeVarLong(packet.lastActionTick);
        buffer.writeUtf(packet.lastAction == null ? "IDLE" : packet.lastAction, 64);
    }

    public static SovereignPlayerActorStatePacket decode(FriendlyByteBuf buffer) {
        return new SovereignPlayerActorStatePacket(buffer.readUUID(), buffer.readUtf(32), buffer.readUtf(128),
                buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
                buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
                buffer.readFloat(), buffer.readFloat(), buffer.readBoolean(), buffer.readBoolean(),
                buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean(),
                buffer.readItem(), buffer.readItem(), buffer.readItem(), buffer.readItem(),
                buffer.readItem(), buffer.readItem(), buffer.readVarLong(), buffer.readVarLong(), buffer.readUtf(64));
    }

    public static void handle(SovereignPlayerActorStatePacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientSovereignPlayerActorState.accept(packet)));
        context.setPacketHandled(true);
    }
}
