package test.lattice.core.line;

import cn.kycraft.lattice.content.line.Line;
import cn.kycraft.lattice.content.line.LineBlocks;
import cn.kycraft.lattice.content.line.LineNetwork;
import cn.kycraft.lattice.content.line.Section;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;

/** A short, removable wire owned by one test item, including both cells of a slope. */
final class TraySample {
    static final BooleanProperty WIRED = BooleanProperty.create("wired");
    static final ResourceLocation WIRE = ResourceLocation.parse("lattice:test_tray_wire");

    static boolean owns(Line line, BlockPos pos) {
        return line.type().equals(WIRE) && Long.toString(pos.asLong()).equals(line.data().get(WIRE));
    }

    static boolean remove(LineNetwork net, BlockPos pos) {
        for (var segment : net.nearby(Vec3.atCenterOf(pos), .5)) {
            var line = net.line(segment.id());
            if (!owns(line, pos)) continue;
            net.remove(line.id(), line.revision());
            return true;
        }
        return false;
    }

    static boolean add(ServerLevel server, BlockPos pos, Vec3 start, Vec3 end) {
        var net = LineNetwork.get(server);
        var carrier = LineBlocks.install(server, pos, TestTrays.CHANNEL);
        // The two halves of a slope share a single straight segment after capture.
        var segment = net.nearby(start.lerp(end, .5), 0).stream()
                .filter(s -> s.id().equals(carrier.id())).findFirst().orElseThrow();
        var occupancy = net.members(carrier.id());
        for (int slot = 0; slot < carrier.slots(); slot++) {
            var pass = new Section.Pass(carrier.id(), segment.project(start), segment.project(end), slot);
            if (occupancy.values().stream().flatMap(List::stream).anyMatch(pass::overlaps)) continue;
            net.install(Line.create(WIRE, 1 / 16d, List.of(pass)).withData(Map.of(WIRE, Long.toString(pos.asLong()))));
            return true;
        }
        return false;
    }
}
