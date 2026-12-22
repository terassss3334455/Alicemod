package net.teramods.alicemod.item;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.util.AliceSummonDiagnostics;

import java.util.function.Supplier;

/** Same Forge spawn egg behavior with diagnostic checkpoints around both use routes. */
public final class AliceSpawnEggItem extends ForgeSpawnEggItem {
    public AliceSpawnEggItem(Supplier<? extends EntityType<? extends Mob>> type,
                              int backgroundColor, int highlightColor, Item.Properties properties) {
        super(type, backgroundColor, highlightColor, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!AliceSummonDiagnostics.isEnabled()) return super.useOn(context);

        ItemStack stack = context.getItemInHand();
        Level level = context.getLevel();
        var pos = context.getClickedPos();
        var face = context.getClickedFace();
        var targetPos = pos.relative(face);
        String details = "route=useOn item=" + BuiltInRegistries.ITEM.getKey(this)
                + " expectedType=" + BuiltInRegistries.ENTITY_TYPE.getKey(AliceMOD.ALICE.get())
                + " side=" + (level.isClientSide ? "CLIENT" : "SERVER")
                + " clicked=" + pos + " face=" + face + " adjacent=" + targetPos
                + " clickedBlock=" + BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock())
                + " adjacentBlock=" + BuiltInRegistries.BLOCK.getKey(level.getBlockState(targetPos).getBlock())
                + " stackBefore=" + stack.getCount()
                + " player=" + (context.getPlayer() == null ? "null" : AliceSummonDiagnostics.shortId(context.getPlayer().getUUID()));
        AliceSummonDiagnostics.log("SPAWN_EGG_USE_ON_BEGIN", details);
        try {
            InteractionResult result = super.useOn(context);
            AliceSummonDiagnostics.log("SPAWN_EGG_USE_ON_END", details
                    + " result=" + result + " consumesAction=" + result.consumesAction()
                    + " stackAfter=" + stack.getCount());
            return result;
        } catch (RuntimeException | Error exception) {
            AliceSummonDiagnostics.exception("SPAWN_EGG_USE_ON_EXCEPTION", details, exception);
            throw exception;
        }
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (!AliceSummonDiagnostics.isEnabled()) return super.use(level, player, hand);

        ItemStack stack = player.getItemInHand(hand);
        String details = "route=use item=" + BuiltInRegistries.ITEM.getKey(this)
                + " expectedType=" + BuiltInRegistries.ENTITY_TYPE.getKey(AliceMOD.ALICE.get())
                + " side=" + (level.isClientSide ? "CLIENT" : "SERVER")
                + " hand=" + hand + " stackBefore=" + stack.getCount()
                + " player=" + AliceSummonDiagnostics.shortId(player.getUUID())
                + " inWater=" + player.isInWater();
        AliceSummonDiagnostics.log("SPAWN_EGG_USE_BEGIN", details);
        try {
            InteractionResultHolder<ItemStack> result = super.use(level, player, hand);
            AliceSummonDiagnostics.log("SPAWN_EGG_USE_END", details
                    + " result=" + result.getResult() + " stackAfter=" + result.getObject().getCount());
            return result;
        } catch (RuntimeException | Error exception) {
            AliceSummonDiagnostics.exception("SPAWN_EGG_USE_EXCEPTION", details, exception);
            throw exception;
        }
    }
}
