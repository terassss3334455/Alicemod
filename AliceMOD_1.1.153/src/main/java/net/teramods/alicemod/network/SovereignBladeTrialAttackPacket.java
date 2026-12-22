package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;

import java.util.function.Supplier;

/** Empty client intent. Target, direction, reach and hit result are all chosen by the server. */
public final class SovereignBladeTrialAttackPacket {
    public SovereignBladeTrialAttackPacket() {}

    public static void encode(SovereignBladeTrialAttackPacket packet, FriendlyByteBuf buffer) {
        // Intentionally empty: never trust a client-supplied target, position or damage amount.
    }

    public static SovereignBladeTrialAttackPacket decode(FriendlyByteBuf buffer) {
        return new SovereignBladeTrialAttackPacket();
    }

    public static void handle(SovereignBladeTrialAttackPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender != null) SovereignBladeTrialService.handleAttack(sender);
        });
        context.setPacketHandled(true);
    }
}
