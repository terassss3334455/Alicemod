package net.teramods.alicemod.util;

import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerPlayer;
import net.teramods.alicemod.entity.AliceEntity;
import net.teramods.alicemod.entity.AliceGraveEntity;
import net.teramods.alicemod.blockentity.AliceGraveBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

public final class AliceServiceBridge {
    private AliceServiceBridge() {}
    public static void storeAlice(ServerPlayer player, AliceEntity alice) { AliceService.storeAlice(player, alice); }
    public static void recoverGrave(Player player, AliceGraveEntity grave) { AliceService.recoverGrave(player, grave); }
    public static void recoverGrave(ServerPlayer player, Level level, BlockPos pos, AliceGraveBlockEntity grave) { AliceService.recoverGrave(player, level, pos, grave); }
}
