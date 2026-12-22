package net.teramods.alicemod.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.teramods.alicemod.sovereign.blade.SovereignBladeTrialService;

import javax.annotation.Nullable;
import java.util.List;

/**
 * A distinct, non-stackable trial weapon. Its attacks are handled only by
 * Left-click uses a target-free C2S intent and server ray sweep; right-click uses
 * Item#use and a separate server-side single-target ray query. It deliberately has
 * no vanilla sword damage or durability component.
 */
public final class SovereignBladeTrialSwordItem extends Item {
    private static final String MODE_TAG = "AliceMOD.SovereignTrialBladeMode";
    public static final int MODE_RAY_SWEEP = 0;
    public static final int MODE_DIRECT_TARGET = 1;
    public static final int MODE_WORLD_ENTITIES = 2;

    public SovereignBladeTrialSwordItem(Properties properties) {
        super(properties);
    }

    public static int getMode(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return MODE_RAY_SWEEP;
        CompoundTag tag = stack.getOrCreateTag();
        int mode = Math.floorMod(tag.getInt(MODE_TAG), 3);
        if (!tag.contains(MODE_TAG) || tag.getInt(MODE_TAG) != mode) tag.putInt(MODE_TAG, mode);
        return mode;
    }

    public static int cycleMode(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return MODE_RAY_SWEEP;
        int next = (getMode(stack) + 1) % 3;
        stack.getOrCreateTag().putInt(MODE_TAG, next);
        return next;
    }

    public static Component getModeComponent(ItemStack stack) {
        return switch (getMode(stack)) {
            case MODE_DIRECT_TARGET -> Component.translatable("mode.alicemod.sovereign_trial.direct");
            case MODE_WORLD_ENTITIES -> Component.translatable("mode.alicemod.sovereign_trial.world");
            default -> Component.translatable("mode.alicemod.sovereign_trial.sweep");
        };
    }

    /**
     * Right-click ability: the server selects exactly one entity under the player's
     * authoritative look ray. No client target ID, hit point or damage value is accepted.
     * This is separate from the left-click packet, which sweeps through multiple targets.
     */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && level instanceof ServerLevel
                && player instanceof ServerPlayer serverPlayer) {
            switch (getMode(stack)) {
                case MODE_DIRECT_TARGET -> SovereignBladeTrialService.handleDirectTarget(serverPlayer, hand);
                case MODE_WORLD_ENTITIES -> SovereignBladeTrialService.handleWorldEntities(serverPlayer, hand);
                default -> { /* Sweep mode is activated by the left-click attack input. */ }
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.alicemod.sovereign_blade_trial")
                .withStyle(ChatFormatting.LIGHT_PURPLE));
        tooltip.add(Component.translatable("tooltip.alicemod.sovereign_blade_trial.detail")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.alicemod.sovereign_blade_trial.mode", getModeComponent(stack))
                .withStyle(ChatFormatting.AQUA));
        super.appendHoverText(stack, level, tooltip, flag);
    }
}
