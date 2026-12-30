package test.lattice.core.line;

import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.TrayPath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.DOUBLE_BLOCK_HALF;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;
import static net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER;
import static net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER;
import static test.lattice.core.line.TraySample.WIRED;

final class TestSlopeBlock extends Block {
    private final Map<BlockState, VoxelShape> shapes = getShapeForEachState(TestSlopeBlock::steps);

    TestSlopeBlock(Properties properties) {
        super(properties.noOcclusion().strength(.5f).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
        registerDefaultState(defaultBlockState().setValue(DOUBLE_BLOCK_HALF, LOWER).setValue(WIRED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HORIZONTAL_FACING, DOUBLE_BLOCK_HALF, WIRED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        var above = context.getClickedPos().above();
        var level = context.getLevel();
        var state = defaultBlockState().setValue(HORIZONTAL_FACING, context.getHorizontalDirection());
        var collision = context.getPlayer() == null ? CollisionContext.empty() : CollisionContext.of(context.getPlayer());
        if (level.isOutsideBuildHeight(above) || !level.getBlockState(above).canBeReplaced(context)
                || !level.isUnobstructed(state.setValue(DOUBLE_BLOCK_HALF, UPPER), above, collision))
            return null;
        return state;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        level.setBlock(pos.above(), state.setValue(DOUBLE_BLOCK_HALF, UPPER), UPDATE_ALL);
        if (level instanceof ServerLevel server) LineBlocks.install(server, pos, TestTrays.CHANNEL);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState neighbour,
                                     LevelAccessor level, BlockPos pos, BlockPos other) {
        Direction partner = state.getValue(DOUBLE_BLOCK_HALF) == LOWER ? Direction.UP : Direction.DOWN;
        if (side == partner && (!neighbour.is(this) || neighbour.getValue(DOUBLE_BLOCK_HALF) == state.getValue(DOUBLE_BLOCK_HALF)
                || neighbour.getValue(HORIZONTAL_FACING) != state.getValue(HORIZONTAL_FACING)))
            return Blocks.AIR.defaultBlockState();
        return super.updateShape(state, side, neighbour, level, pos, other);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (level instanceof ServerLevel server && !next.is(this)) {
            if (state.getValue(DOUBLE_BLOCK_HALF) == LOWER) TraySample.remove(LineNetwork.get(server), pos);
            LineBlocks.remove(server, pos, TestTrays.CHANNEL);
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
        if (!stack.is(Items.REDSTONE)) return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        if (level instanceof ServerLevel server) {
            var low = state.getValue(DOUBLE_BLOCK_HALF) == LOWER ? pos : pos.below();
            var dir = state.getValue(HORIZONTAL_FACING);
            boolean wired = !TraySample.remove(LineNetwork.get(server), low)
                    && TraySample.add(server, low, Vec3.atCenterOf(low).relative(dir, -.5),
                            Vec3.atCenterOf(low.above()).relative(dir, .5));
            level.setBlockAndUpdate(low, level.getBlockState(low).setValue(WIRED, wired));
            level.setBlockAndUpdate(low.above(), level.getBlockState(low.above()).setValue(WIRED, wired));
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    // Use a stepped envelope for picking and collision, leaving the material path at exactly 45 degrees.
    private static VoxelShape steps(BlockState state) {
        var facing = state.getValue(HORIZONTAL_FACING);
        var path = TrayPath.slope(facing, state.getValue(DOUBLE_BLOCK_HALF) == UPPER);
        var margins = facing.getAxis() == Direction.Axis.X ? new Vec3(0, .25, .3125) : new Vec3(.3125, .25, 0);
        VoxelShape result = Shapes.empty();
        for (var box : path.boxes(4, margins)) result = Shapes.or(result, Shapes.create(box));
        return result;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state);
    }
}
