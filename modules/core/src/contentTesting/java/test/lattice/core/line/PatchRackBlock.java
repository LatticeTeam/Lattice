package test.lattice.core.line;

import cn.kycraft.lattice.content.line.Line;
import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineEntry;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.LineSocket;
import cn.kycraft.lattice.content.line.Section;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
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

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;

final class PatchRackBlock extends Block {
    private final Map<BlockState, VoxelShape> shapes = getShapeForEachState(state -> {
        var front = state.getValue(HORIZONTAL_FACING);
        return Shapes.or(box(front, 0, 0, 0, 16, 16, 10), box(front, 0, 0, 10, 1, 16, 16),
                box(front, 15, 0, 10, 16, 16, 16));
    });

    PatchRackBlock(Properties properties) {
        super(properties.noOcclusion().lightLevel(s -> 9).strength(1).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HORIZONTAL_FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(HORIZONTAL_FACING, context.getHorizontalDirection().getOpposite());
    }

    static Vec3 local(Direction front, double x, double y, double z) {
        return new Vec3(.5, y, .5).relative(front, z - .5).relative(front.getCounterClockWise(), x - .5);
    }

    private static VoxelShape box(Direction front, int a, int b, int c, int x, int y, int z) {
        return Shapes.create(new AABB(local(front, a / 16d, b / 16d, c / 16d),
                local(front, x / 16d, y / 16d, z / 16d)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state);
    }

    private static Line.Port socket(BlockPos pos, String name) {
        return new Line.Port(UUID.nameUUIDFromBytes(("test-rack:" + pos.asLong()).getBytes(StandardCharsets.UTF_8)), name);
    }

    static final ResourceLocation LEFT = ResourceLocation.parse("lattice:rack_copper");
    static final ResourceLocation RIGHT = ResourceLocation.parse("lattice:rack_fibre");
    static final int PORTS = 6;

    static Line channel(BlockPos pos, BlockState state, ResourceLocation channel) {
        if (!LEFT.equals(channel) && !RIGHT.equals(channel)) return null;
        var front = state.getValue(HORIZONTAL_FACING);
        double x = channel.equals(LEFT) ? .125 : .875;
        return LineBlocks.template(pos, channel, 6 * PORTS, .045,
                local(front, x, 0, .875), local(front, x, 1, .875));
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
        if (level instanceof ServerLevel server && !previous.is(this)) {
            LineBlocks.install(server, pos, LEFT);
            LineBlocks.install(server, pos, RIGHT);
            var net = LineNetwork.get(server);
            for (int slot = 0; slot < 2 * PORTS; slot++) {
                net.installSocket(panel(pos, state, false, slot));
                net.installSocket(panel(pos, state, true, slot));
            }
        }
    }

    private static LineSocket panel(BlockPos pos, BlockState state, boolean fibre, int slot) {
        var front = state.getValue(HORIZONTAL_FACING);
        double x = .215 + slot % PORTS * .046;
        double y = (slot >= PORTS ? 11 : 6) / 16d;
        var point = Vec3.atLowerCornerOf(pos).add(local(front, fibre ? 1 - x : x, y, .6375));
        return new LineSocket(socket(pos, (fibre ? "LC" : "ETH") + (slot + 1)),
                fibre ? TestCables.LC : TestCables.RJ45, point, Vec3.atLowerCornerOf(front.getNormal()));
    }

    static LineEntry entry(BlockPos pos, BlockState state, LineEntry.Request request) {
        boolean fibre = request.fitting().equals(Optional.of(TestCables.LC));
        if (!fibre && !request.fitting().equals(Optional.of(TestCables.RJ45))) return null;
        var front = state.getValue(HORIZONTAL_FACING);
        if (request.face() != front && !request.face().getAxis().isVertical()) return null;
        String family = fibre ? "LC" : "ETH";
        int slot = -1;
        if (request.socket().isEmpty()) {
            var horizontal = front.getCounterClockWise();
            double x = .5 + request.hit().subtract(.5, 0, .5).dot(Vec3.atLowerCornerOf(horizontal.getNormal()));
            if (request.face() == front && (x > .5) != fibre) return null;
            int col = (int) Math.round(((fibre ? 1 - x : x) - .215) / .046);
            slot = Math.clamp(col, 0, PORTS - 1) + (request.hit().y > .55 ? PORTS : 0);
        } else {
            for (int i = 0; i < 2 * PORTS; i++)
                if (request.socket().equals(family + (i + 1))) slot = i;
            if (slot < 0) return null;
        }
        var target = panel(pos, state, fibre, slot);
        Vec3 terminal = target.point().subtract(Vec3.atLowerCornerOf(pos));
        double y = terminal.y;
        int col = slot % PORTS;
        // Two banks per module. Stacked modules keep distinct lanes in the same guide.
        int laneIndex = Math.floorMod(pos.getY(), 3) * PORTS * 2 + slot;
        double pitch = fibre ? .005 : .009;
        double corner = .125 + (laneIndex / PORTS - 2.5) * pitch;
        if (fibre) corner = 1 - corner;
        double depth = .875 + (col - 2.5) * pitch;
        boolean face = request.face() == front;
        double entrance = face ? y + .15 : request.face() == Direction.UP ? 1 : 0;
        var path = new java.util.ArrayList<Vec3>();
        if (face) path.add(local(front, corner, entrance, 1));
        var lead = local(front, corner, entrance, depth);
        path.addAll(bends(.045, List.of(lead, local(front, corner, y, depth),
                terminal.relative(front, depth - .6375), terminal)));
        var lane = new LineEntry.Lane(face ? 1 : 0, fibre ? RIGHT : LEFT, laneIndex);
        return new LineEntry(target.port(), path, Optional.of(lane));
    }

    // Two sockets on a common vertical rack use the rack's own side channel.
    static List<Section> patch(LineNetwork net, BlockPos a, LineEntry head, BlockPos b, LineEntry tail) {
        var route = new java.util.ArrayList<>(head.sections(net, a, false));
        var lane = head.lane().orElseThrow();
        Vec3 point = head.entrance(a);
        var step = b.getY() < a.getY() ? Direction.DOWN : Direction.UP;
        for (int i = 1; i < Math.abs(a.getY() - b.getY()); i++) {
            var next = point.relative(step, 1);
            route.add(LineBlocks.pass(net, a.relative(step, i), lane.channel(), lane.slot(), point, next));
            point = next;
        }
        if (!point.equals(tail.entrance(b)))
            route.add(cn.kycraft.lattice.content.line.LineRouting.conduit(point, tail.entrance(b)));
        route.addAll(tail.sections(net, b, true));
        return route;
    }

    static List<Vec3> bends(double radius, List<Vec3> corners) {
        var result = new java.util.ArrayList<Vec3>();
        result.add(corners.getFirst());
        for (int i = 1; i < corners.size() - 1; i++) {
            Vec3 p = corners.get(i), a = corners.get(i - 1), b = corners.get(i + 1);
            Vec3 start = p.lerp(a, Math.min(.45, radius / p.distanceTo(a)));
            Vec3 end = p.lerp(b, Math.min(.45, radius / p.distanceTo(b)));
            for (int j = 0; j <= 4; j++) {
                double t = j / 4d;
                result.add(start.lerp(p, t).lerp(p.lerp(end, t), t));
            }
        }
        result.add(corners.getLast());
        return List.copyOf(result);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!next.is(this) && level instanceof ServerLevel server) {
            var network = LineNetwork.get(server);
            for (int i = 1; i <= 2 * PORTS; i++) {
                network.removeSocket(socket(pos, "ETH" + i));
                network.removeSocket(socket(pos, "LC" + i));
            }
            LineBlocks.remove(server, pos, LEFT);
            LineBlocks.remove(server, pos, RIGHT);
        }
        super.onRemove(state, level, pos, next, moving);
    }
}
