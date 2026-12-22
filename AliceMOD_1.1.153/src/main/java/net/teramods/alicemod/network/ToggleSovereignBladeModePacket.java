package net.teramods.alicemod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraftforge.network.NetworkEvent;
import net.teramods.alicemod.item.NamelessSovereignBladeItem;
import net.teramods.alicemod.item.DigitalSeveranceBladeItem;
import net.teramods.alicemod.item.SovereignBladeTrialSwordItem;

import java.util.function.Supplier;

/** Server-authoritative toggle for the exact held Sovereign Blade stack. */
public record ToggleSovereignBladeModePacket() {
    public static void encode(ToggleSovereignBladeModePacket packet, FriendlyByteBuf buffer) { }
    public static ToggleSovereignBladeModePacket decode(FriendlyByteBuf buffer) {
        return new ToggleSovereignBladeModePacket();
    }
    public static void handle(ToggleSovereignBladeModePacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null || !player.isAlive() || player.isSpectator()) return;
            for (InteractionHand hand : InteractionHand.values()) {
                var stack = player.getItemInHand(hand);
                if (stack.getItem() instanceof SovereignBladeTrialSwordItem) {
                    int mode = SovereignBladeTrialSwordItem.cycleMode(stack);
                    player.displayClientMessage(Component.translatable(
                            "message.alicemod.sovereign_trial_mode", SovereignBladeTrialSwordItem.getModeComponent(stack)), true);
                    return;
                }
                if (stack.getItem() instanceof NamelessSovereignBladeItem) {
                    int mode = NamelessSovereignBladeItem.cycleMode(stack);
                    String label = switch (mode) {
                        case NamelessSovereignBladeItem.MODE_DIRECT_TARGET -> "直接対象";
                        case NamelessSovereignBladeItem.MODE_WORLD_ENTITIES -> "全ワールド対象";
                        default -> "通常掃射";
                    };
                    player.displayClientMessage(Component.literal("主権剣のモード: " + label), true);
                    return;
                }
                if (stack.getItem() instanceof DigitalSeveranceBladeItem) {
                    int mode = DigitalSeveranceBladeItem.cycleMode(stack);
                    String label = switch (mode) {
                        case DigitalSeveranceBladeItem.MODE_SELECTED_MODULE -> "選択JAR全体封鎖";
                        case DigitalSeveranceBladeItem.MODE_WORLD_MODULES -> "ワールド全モジュール封鎖";
                        default -> "個体のみ";
                    };
                    player.displayClientMessage(Component.literal("デジタル断絶剣のモード: " + label), true);
                    return;
                }
            }
        });
        context.setPacketHandled(true);
    }
}
