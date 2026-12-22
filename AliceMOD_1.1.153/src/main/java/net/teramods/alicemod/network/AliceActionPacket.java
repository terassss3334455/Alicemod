package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.data.AliceData;
import net.teramods.alicemod.util.AliceService;

import java.util.function.Supplier;

public record AliceActionPacket(Action action, int value) {
    public enum Action {
        SUMMON, STORE, TOGGLE_BATTLE, EX, RANGED, SPIN, GUARD,
        GACHA_ONE, GACHA_TEN, DEPOSIT_DIAMONDS, LEVEL_UP,
        UPGRADE_EX, UPGRADE_NS, UPGRADE_PS, UPGRADE_SS, UPGRADE_STAR,
        SHOP_BUY, FETCH_GRAVE, PET, AVATAR_EX, AVATAR_RANGED
    }
    public static void encode(AliceActionPacket packet, FriendlyByteBuf buf) {
        buf.writeEnum(packet.action);
        buf.writeInt(packet.value);
    }
    public static AliceActionPacket decode(FriendlyByteBuf buf) { return new AliceActionPacket(buf.readEnum(Action.class), buf.readInt()); }
    public static void handle(AliceActionPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null && !player.isRemoved()) AliceService.handle(player, packet.action, packet.value);
        });
        context.setPacketHandled(true);
    }
}
