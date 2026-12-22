package net.teramods.alicemod.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.blockentity.AliceGraveBlockEntity;
import net.teramods.alicemod.util.AliceServiceBridge;

/** A real, owner-locked memorial block. It consumes clicks before the tablet item can open its UI. */
public final class AliceGraveBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    private static final VoxelShape SHAPE = Shapes.or(
            box(1, 0, 3, 15, 3, 13),
            box(3, 3, 4, 13, 14, 12),
            box(2, 14, 3, 14, 16, 13));

    public AliceGraveBlock() {
        super(BlockBehaviour.Properties.of().strength(3.5F, 9.0F).sound(SoundType.DEEPSLATE)
                .lightLevel(state -> 4).noOcclusion());
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new AliceGraveBlockEntity(pos, state); }
    @Override public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return SHAPE; }
    @Override public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return SHAPE; }

    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                           InteractionHand hand, BlockHitResult hit) {
        BlockEntity raw = level.getBlockEntity(pos);
        if (!(raw instanceof AliceGraveBlockEntity grave)) return InteractionResult.sidedSuccess(level.isClientSide);

        {
            java.util.UUID owner = grave.getOwnerId();
            boolean holdingTablet = player.getItemInHand(hand).is(AliceMOD.TABLET.get());
            if (owner == null || !owner.equals(player.getUUID())) {
                // Do not let AliceTabletItem#useOn steal this click and open the tablet over the grave.
                if (holdingTablet) return InteractionResult.sidedSuccess(level.isClientSide);
                return InteractionResult.FAIL;
            }
            if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
                AliceServiceBridge.recoverGrave(serverPlayer, level, pos, grave);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
