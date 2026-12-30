package test.lattice.core.line;

import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.TrayPath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.Map;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;

final class CornerTrayBlock extends Block {
    private final Map<BlockState, VoxelShape> shapes = getShapeForEachState(CornerTrayBlock::shape);

    CornerTrayBlock(Properties properties) {
        super(properties.noOcclusion().strength(.5f).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HORIZONTAL_FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(HORIZONTAL_FACING, context.getHorizontalDirection());
    }

    static TrayPath path(BlockState state) {
        var direction = state.getValue(HORIZONTAL_FACING);
        var centre = new Vec3(.5, .5, .5);
        return new TrayPath(PatchRackBlock.bends(.21, List.of(centre.relative(direction, -.5), centre,
                centre.relative(direction.getClockWise(), .5))));
    }

    private static VoxelShape shape(BlockState state) {
        var d = state.getValue(HORIZONTAL_FACING).getClockWise();
        return Shapes.or(box(d, 0, 4, 3, 13, 5, 13), box(d, 3, 4, 13, 13, 5, 16),
                box(d, 0, 5, 3, 13, 12, 4), box(d, 12, 5, 4, 13, 12, 16),
                box(d, 0, 5, 12, 4, 12, 13), box(d, 3, 5, 13, 4, 12, 16));
    }

    private static VoxelShape box(Direction d, int x, int y, int z, int u, int v, int w) {
        return Shapes.create(new AABB(PatchRackBlock.local(d, x / 16d, y / 16d, z / 16d),
                PatchRackBlock.local(d, u / 16d, v / 16d, w / 16d)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
        if (level instanceof ServerLevel server && !previous.is(this))
            LineBlocks.install(server, pos, TestTrays.CHANNEL);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (level instanceof ServerLevel server && !next.is(this)) LineBlocks.remove(server, pos, TestTrays.CHANNEL);
        super.onRemove(state, level, pos, next, moving);
    }
}
