package net.teramods.alicemod.item;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.entity.BinahEntity;

/** A craftable one-use relic that calls Binah to the clicked ground position. */
public final class BinahSummonItem extends Item {
    public BinahSummonItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        BlockPos ground = context.getClickedPos();

        // Binah is anchored to terrain, so summon only from the upper face of a solid block.
        if (context.getClickedFace() != Direction.UP) {
            if (player != null && level.isClientSide) {
                player.displayClientMessage(Component.translatable("message.alicemod.binah_summon_ground_only"), true);
            }
            return InteractionResult.PASS;
        }

        BlockPos spawnPos = ground.above();
        if (level.isClientSide) return InteractionResult.sidedSuccess(true);
        if (!(level instanceof ServerLevel server)) return InteractionResult.FAIL;

        if (!level.getBlockState(ground).isFaceSturdy(level, ground, Direction.UP)
                || !level.getBlockState(spawnPos).getCollisionShape(level, spawnPos).isEmpty()
                || !level.getBlockState(spawnPos.above()).getCollisionShape(level, spawnPos.above()).isEmpty()
                || !server.getWorldBorder().isWithinBounds(spawnPos)) {
            if (player != null) player.displayClientMessage(Component.translatable("message.alicemod.binah_summon_invalid_site"), true);
            return InteractionResult.FAIL;
        }

        BinahEntity binah = AliceMOD.BINAH.get().create(level);
        if (binah == null) {
            if (player != null) player.displayClientMessage(Component.translatable("message.alicemod.summon_failed"), true);
            return InteractionResult.FAIL;
        }

        float yaw = player != null ? player.getYRot() : 0.0F;
        binah.moveTo(spawnPos.getX() + 0.5D, spawnPos.getY(), spawnPos.getZ() + 0.5D, yaw, 0.0F);
        if (!level.noCollision(binah) || !server.addFreshEntity(binah)) {
            binah.discard();
            if (player != null) player.displayClientMessage(Component.translatable("message.alicemod.binah_summon_invalid_site"), true);
            return InteractionResult.FAIL;
        }

        if (player == null || !player.getAbilities().instabuild) context.getItemInHand().shrink(1);
        if (player != null) player.getCooldowns().addCooldown(this, 40);
        server.playSound(null, spawnPos, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 2.0F, 0.45F);
        if (player != null) player.displayClientMessage(Component.translatable("message.alicemod.binah_summoned"), true);
        return InteractionResult.sidedSuccess(false);
    }
}
