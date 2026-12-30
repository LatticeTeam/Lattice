package test.lattice.core.line;

import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.TrayOpening;
import cn.kycraft.lattice.content.line.TrayPath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;
import static test.lattice.core.line.TraySample.WIRED;

final class TestTrayBlock extends Block {
    static final BooleanProperty BEND = BooleanProperty.create("bend");
    private final Map<BlockState, VoxelShape> shapes = getShapeForEachState(TestTrayBlock::shape);

    TestTrayBlock(Properties properties) {
        super(properties.noOcclusion().strength(.5f).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
        registerDefaultState(defaultBlockState().setValue(BEND, false).setValue(WIRED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HORIZONTAL_FACING, BEND, WIRED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(HORIZONTAL_FACING, context.getHorizontalDirection());
    }

    static TrayPath path(BlockState state) {
        var facing = state.getValue(HORIZONTAL_FACING);
        return TrayPath.between(facing.getOpposite(), state.getValue(BEND) ? Direction.UP : facing);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
        if (level instanceof ServerLevel server && !previous.is(this))
            LineBlocks.install(server, pos, TestTrays.CHANNEL);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (level instanceof ServerLevel server && !next.is(this)) {
            TraySample.remove(LineNetwork.get(server), pos);
            LineBlocks.remove(server, pos, TestTrays.CHANNEL);
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
        if (!stack.isEmpty() && !stack.is(Items.REDSTONE)) return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        if (level instanceof ServerLevel server) {
            var net = LineNetwork.get(server);
            if (stack.isEmpty()) {
                LineBlocks.remove(server, pos, TestTrays.CHANNEL);
                state = state.cycle(BEND);
            } else if (!TraySample.remove(net, pos) && !state.getValue(BEND)) {
                var centre = Vec3.atCenterOf(pos);
                var path = path(state);
                TraySample.add(server, pos, centre.relative(path.entry(), .5), centre.relative(path.exit(), .5));
            }
            // One centred sample and one standard-size hole fit in a single synced blockstate bit.
            var facing = state.getValue(HORIZONTAL_FACING);
            var holes = TrayOpening.scan(net, pos, wall(facing), facing.getAxis(), 1 / 16d, line -> TraySample.owns(line, pos));
            level.setBlockAndUpdate(pos, state.setValue(WIRED, !holes.isEmpty()));
            if (stack.isEmpty()) LineBlocks.install(server, pos, TestTrays.CHANNEL);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    private static AABB boxAt(Direction facing, int x, int y, int z, int x2, int y2, int z2) {
        var corner = new Vec3(.5, 0, .5).relative(facing, -.5).relative(facing.getClockWise(), -.5);
        return new AABB(corner.relative(facing, x / 16d).relative(facing.getClockWise(), z / 16d).add(0, y / 16d, 0),
                corner.relative(facing, x2 / 16d).relative(facing.getClockWise(), z2 / 16d).add(0, y2 / 16d, 0));
    }

    private static AABB wall(Direction facing) {
        return boxAt(facing, 12, 5, 4, 13, 16, 12);
    }

    private static VoxelShape shape(BlockState state) {
        var face = state.getValue(HORIZONTAL_FACING);
        boolean bend = state.getValue(BEND);
        int end = bend ? 13 : 16;
        var base = Shapes.or(Shapes.create(boxAt(face, 0, 4, 3, end, 5, 13)),
                Shapes.create(boxAt(face, 0, 5, 3, end, 12, 4)), Shapes.create(boxAt(face, 0, 5, 12, end, 12, 13)));
        if (!bend) return base;
        var panel = Shapes.create(wall(face));
        if (state.getValue(WIRED))
            panel = Shapes.join(panel, Shapes.create(boxAt(face, 12, 6, 6, 13, 10, 10)),
                    BooleanOp.ONLY_FIRST);
        return Shapes.or(base, panel, Shapes.create(boxAt(face, 4, 12, 3, 5, 16, 13)),
                Shapes.create(boxAt(face, 5, 12, 3, 13, 16, 4)), Shapes.create(boxAt(face, 5, 12, 12, 13, 16, 13)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state);
    }
}
