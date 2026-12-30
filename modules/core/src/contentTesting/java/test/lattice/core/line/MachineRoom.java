package test.lattice.core.line;

import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.Line;
import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineEntry;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.LinePull;
import cn.kycraft.lattice.content.line.Section;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static net.minecraft.core.Direction.EAST;
import static net.minecraft.core.Direction.NORTH;
import static net.minecraft.core.Direction.SOUTH;
import static net.minecraft.core.Direction.UP;
import static net.minecraft.core.Direction.WEST;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;

/** Development fixture. Build only in a completely empty, loaded volume. */
final class MachineRoom {
    private final ServerLevel level;
    private final BlockPos origin;
    private final LineNetwork net;
    private record Cabinet(String id, BlockPos base, Line tray) {}
    private record Patch(Line wire, Line.Port a, Line.Port b) {}
    private final List<Cabinet> cabinets = new ArrayList<>();
    private final List<Patch> patches = new ArrayList<>();

    MachineRoom(ServerLevel level, BlockPos origin) {
        this.level = level;
        this.origin = origin;
        net = LineNetwork.get(level);
    }

    boolean clear() {
        for (var p : BlockPos.betweenClosed(origin, origin.offset(18, 8, 16))) {
            if (level.isOutsideBuildHeight(p) || !level.hasChunkAt(p) || !level.isEmptyBlock(p)) return false;
        }
        var box = new AABB(Vec3.atLowerCornerOf(origin), Vec3.atLowerCornerOf(origin.offset(19, 9, 17)));
        return net.nearby(box.getCenter(), 9.5).stream().noneMatch(s -> {
            var bounds = box.inflate(s.radius());
            return bounds.contains(s.a()) || bounds.contains(s.b()) || bounds.clip(s.a(), s.b()).isPresent();
        });
    }

    int build() {
        shell();
        // The overhead run goes north, turns east, climbs one level, then turns south.
        for (int z = 12; z > 3; z--)
            bay(3, 5, z, NORTH, EAST, z >= 7 ? "B0" + (z - 6) : null, false);
        corner(3, 5, NORTH);
        for (int x = 4; x <= 14; x++)
            bay(x, x > 9 ? 6 : 5, 3, EAST, SOUTH, x >= 5 && x <= 13 ? "A0" + (x - 4) : null, x == 9);
        corner(15, 6, EAST);
        for (int z = 4; z <= 12; z++)
            bay(15, 6, z, SOUTH, WEST, z >= 7 ? "C0" + (z - 6) : null, false);

        for (int i = 1; i < cabinets.size(); i++) link(cabinets.get(i - 1), cabinets.get(i), false);
        link(cabinets.getFirst(), cabinets.getLast(), true);
        net.installAll(patches.stream().map(Patch::wire).toList());
        for (var patch : patches) {
            net.connect(patch.wire.a().port(), patch.a);
            net.connect(patch.wire.b().port(), patch.b);
        }
        return patches.size();
    }

    // Release only the last run beyond the cabinet guide. Keep the measured length,
    // the label on the loose plug and the opposite socket in the previous cabinet.
    Line unplugSample() {
        var socket = entry(origin.offset(9, 3, 3), TestCables.COPPER, 3).socket();
        var end = net.mate(socket).orElseThrow();
        var wire = net.line(net.owner(end).orElseThrow());
        if (!wire.b().port().equals(end)) throw new IllegalStateException("Expected A05.3 incoming patch");
        var route = new ArrayList<>(wire.route());
        var tail = (Section.Run) route.removeLast();
        var mount = tail.points().getFirst();
        var bend = PatchRackBlock.bends(.052, List.of(mount, mount.add(0, -.026, 0),
                mount.add(.065, -.068, .105), mount.add(.135, -.112, .16),
                mount.add(.155, -.164, .172), mount.add(.16, -.286, .175)));
        var shape = new ArrayList<Vec3>();
        var curve = net.preview(List.of(new Section.Run(tail.shape(), bend)));
        double scale = net.preview(List.of(tail)).length() / curve.length();
        for (var point : bend) shape.add(mount.add(point.subtract(mount).scale(scale)));
        route.add(new Section.Run(tail.shape(), shape));
        var released = wire.edit(route, wire.attachments());
        net.disconnect(end);
        net.update(released);
        return released;
    }

    private void set(int x, int y, int z, Block block) {
        level.setBlock(origin.offset(x, y, z), block.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private void shell() {
        for (int x = 0; x <= 18; x++) for (int z = 0; z <= 16; z++) {
            boolean aisle = (x == 6 || x == 12) && z > 5 || z == 5 && x >= 6 && x <= 12;
            boolean vent = (x == 4 || x == 14) && z > 5 && z < 14 || z == 4 && x >= 5 && x <= 13;
            set(x, 0, z, aisle ? Blocks.CYAN_CONCRETE : vent ? Blocks.CHISELED_DEEPSLATE
                    : x == 9 && z > 6 && z % 3 == 0 ? Blocks.SEA_LANTERN : Blocks.SMOOTH_STONE);
            boolean strip = (x == 5 || x == 13 || x == 9) && z % 4 != 0;
            set(x, 8, z, strip ? Blocks.SEA_LANTERN : z % 4 == 0 ? Blocks.POLISHED_DEEPSLATE : Blocks.IRON_BLOCK);
            if (x != 0 && x != 18 && z != 0 && z != 16) continue;
            for (int y = 1; y <= 7; y++) {
                boolean column = (x == 0 || x == 18 ? z : x + 1) % 4 == 0;
                Block material = column || y == 1 || y == 7 ? Blocks.POLISHED_DEEPSLATE
                        : y == 5 ? Blocks.CYAN_CONCRETE : y == 6 ? Blocks.LIGHT_GRAY_CONCRETE : Blocks.WHITE_CONCRETE;
                if (column && y > 1 && y <= 4) material = Blocks.SEA_LANTERN;
                if (z == 16 && x > 6 && x < 12 && y <= 4) material = Blocks.LIGHT_BLUE_STAINED_GLASS;
                if (z == 16 && x == 9 && y <= 2) continue;
                set(x, y, z, material);
            }
        }
    }

    private void corner(int x, int y, Direction heading) {
        level.setBlockAndUpdate(origin.offset(x, y, 3), TestTrays.CORNER.getEntry().defaultBlockState()
                .setValue(HORIZONTAL_FACING, heading));
    }

    private void bay(int x, int y, int z, Direction along, Direction front, String name, boolean incline) {
        var tray = origin.offset(x, y, z);
        if (incline) {
            var ramp = TestTrays.SLOPE.getEntry().defaultBlockState().setValue(HORIZONTAL_FACING, along);
            level.setBlockAndUpdate(tray, ramp);
            ramp.getBlock().setPlacedBy(level, tray, ramp, null, ItemStack.EMPTY);
        } else {
            level.setBlockAndUpdate(tray, TestTrays.FLAT.getEntry().defaultBlockState().setValue(HORIZONTAL_FACING, along));
            if ((x + z) % 3 == 0)
                for (int k = y + 1; k < 8; k++) set(x, k, z, Blocks.CHAIN);
        }
        if (name == null) return;
        var base = origin.offset(x, 1, z);
        var module = TestCables.RACK.getEntry().defaultBlockState().setValue(HORIZONTAL_FACING, front);
        for (int j = 0; j < 3; j++) level.setBlockAndUpdate(base.above(j), module);
        cabinets.add(new Cabinet(name, base, LineBlocks.find(net, tray, TestTrays.CHANNEL).orElseThrow()));
    }

    // The upper bank feeds the next cabinet. A separate set of slots returns the last bank to the first.
    private void link(Cabinet a, Cabinet b, boolean returning) {
        var path = LinePull.route(net, a.tray.a().port(), b.tray.b().port()).orElseThrow();
        for (int j = 0; j < 36; j++) {
            int tier = j / 12;
            int port = j % 6 + 1;
            var type = j % 12 < 6 ? TestCables.COPPER : TestCables.FIBRE;
            var head = entry(a.base.above(tier), type, port + (returning ? 0 : 6));
            var tail = entry(b.base.above(tier), type, port + (returning ? 6 : 0));
            int slot = returning ? j + 36 : j;
            double delta = (slot % 12 - 5.5) * .009;
            var offset = new Vec3(delta, (slot / 12 - 2.5) * .009, delta);
            var overhead = new ArrayList<Section.Pass>();
            for (int k = 0; k < path.size(); k++) {
                var pass = (Section.Pass) path.get(k);
                double from = pass.from(), to = pass.to();
                if (k == 0) from += (to - from) * .68;
                if (k == path.size() - 1) to = from + (to - from) * .32;
                overhead.add(new Section.Pass(pass.carrier(), from, to, slot, offset));
            }
            var first = overhead.getFirst();
            var last = overhead.getLast();
            var route = new ArrayList<Section>();
            route.addAll(rise(a.base, tier, head, net.path(first.carrier()).at(first.from()).add(offset)));
            route.addAll(overhead);
            var down = rise(b.base, tier, tail, net.path(last.carrier()).at(last.to()).add(offset));
            for (var section : down.reversed()) {
                if (section instanceof Section.Pass pass)
                    route.add(new Section.Pass(pass.carrier(), pass.to(), pass.from(), pass.slot(), pass.offset()));
                else if (section instanceof Section.Run run)
                    route.add(new Section.Run(run.shape(), run.points().reversed()));
            }
            double length = net.preview(route).length();
            var name = a.id + "." + (tier + 1) + "  /  " + b.id + "." + (tier + 1)
                    + (type.equals(TestCables.FIBRE) ? "  OS2 " : "  CAT 6A ") + port + (returning ? " R" : "");
            var text = new Label(name + String.format(java.util.Locale.ROOT, "  %.2f m", length));
            var cable = CableReel.prepare(type, route, text, head, tail, List.of());
            patches.add(new Patch(cable, head.socket(), tail.socket()));
        }
    }

    private List<Section> rise(BlockPos base, int tier, LineEntry entry, Vec3 tray) {
        var module = base.above(tier);
        var route = new ArrayList<>(entry.sections(net, module, false));
        var point = entry.entrance(module);
        var lane = entry.lane().orElseThrow();
        for (int j = tier + 1; j < 3; j++) {
            var next = point.add(0, 1, 0);
            route.add(LineBlocks.pass(net, base.above(j), lane.channel(), lane.slot(), point, next));
            point = next;
        }
        // Enter over the open rim, keeping the vertical strands in their guides up to the cabinet roof.
        var bend = PatchRackBlock.bends(.14, List.of(point, new Vec3(point.x, tray.y + .5, point.z),
                tray.add(0, .5, 0), tray));
        route.add(new Section.Run(ResourceLocation.parse("lattice:test_riser"), bend));
        return route;
    }

    private LineEntry entry(BlockPos pos, ResourceLocation type, int index) {
        var request = new LineEntry.Request(type, CableReel.fitting(type), UP, Vec3.ZERO, (type.equals(TestCables.FIBRE) ? "LC" : "ETH") + index);
        return java.util.Objects.requireNonNull(level.getCapability(LineEntry.CAPABILITY, pos, request));
    }
}
