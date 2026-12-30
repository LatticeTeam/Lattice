package cn.kycraft.lattice.content.line;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrayGeometryTest {
    private static final ResourceLocation TYPE = ResourceLocation.parse("test:wire");
    private static final BlockPos POS = new BlockPos(-17, 15, 31);
    private static final AABB PANEL = new AABB(.75, .25, .25, .8125, 1, .75);
    private static final double X = PANEL.getCenter().x;
    private final LineNetwork net = new LineNetwork();

    private Line add(Vec3... local) {
        var points = java.util.Arrays.stream(local).map(v -> v.add(Vec3.atLowerCornerOf(POS))).toList();
        var wire = Line.create(TYPE, 1 / 16d, List.of(new Section.Run(TYPE, points)));
        net.install(wire);
        return wire;
    }

    private List<TrayOpening> scan() {
        return TrayOpening.scan(net, POS, PANEL, Direction.Axis.X, 1 / 16d, line -> line.type().equals(TYPE));
    }

    @Test
    void slopesMeetAtTheSharedFaceInAllFourOrientations() {
        for (var side : Direction.Plane.HORIZONTAL) {
            var low = TrayPath.slope(side, false);
            var high = TrayPath.slope(side, true);
            assertEquals(side.getOpposite(), low.entry());
            assertEquals(Direction.UP, low.exit());
            assertEquals(Direction.DOWN, high.entry());
            assertEquals(side, high.exit());
            var a = net.preview(low.template(POS, TYPE, 1, .2).route());
            var b = net.preview(high.template(POS.above(), TYPE, 1, .2).route());
            assertEquals(a.at(a.length()), b.at(0));
            assertEquals(Math.sqrt(2), a.length() + b.length(), 1e-12);
            var corner = TrayPath.between(side, Direction.UP);
            assertEquals(1, net.preview(corner.template(POS, TYPE, 1, .2).route()).length());
        }
        assertThrows(IllegalArgumentException.class, () -> TrayPath.slope(Direction.UP, false));
        assertThrows(IllegalArgumentException.class, () -> TrayPath.between(Direction.EAST, Direction.EAST));
        assertThrows(IllegalArgumentException.class, () -> new TrayPath(List.of(Vec3.ZERO, new Vec3(1.1, 0, 0))));
    }

    @Test
    void steppedBoxesAreLocalAndIndependentOfMaterialLength() {
        var slope = TrayPath.slope(Direction.WEST, false);
        var margins = new Vec3(0, .25, .3125);
        var boxes = slope.boxes(4, margins);
        assertEquals(4, boxes.size());
        assertEquals(new AABB(.875, .25, .1875, 1, .875, .8125), boxes.getFirst());
        assertEquals(new AABB(.5, .625, .1875, .625, 1.25, .8125), boxes.getLast());
        assertEquals(2, slope.points().size());
        assertThrows(IllegalArgumentException.class, () -> slope.boxes(0, margins));
    }

    @Test
    void coincidentWiresHoldTheSameHoleUntilBothAreRemoved() {
        var a = new Vec3(0, .5, .5);
        var b = new Vec3(1, .5, .5);
        var first = add(a, b);
        var second = add(b, new Vec3(X, .5, .5), a);
        var other = TrayPath.between(Direction.WEST, Direction.EAST)
                .template(POS, ResourceLocation.parse("test:tray"), 2, .2);
        net.install(other);
        assertEquals(2, scan().size());
        net.remove(first.id(), first.revision());
        var holes = scan();
        assertEquals(1, holes.size());
        assertEquals(second.id(), holes.getFirst().line());
        assertEquals(new AABB(.75, .375, .375, .8125, .625, .625), holes.getFirst().cutout());
        var open = TrayOpening.perforate(PANEL, holes);
        assertTrue(open.toAabbs().stream().noneMatch(box -> box.contains(X, .5, .5)));
        assertTrue(open.toAabbs().stream().anyMatch(box -> box.contains(X, .7, .5)));
        net.remove(second.id(), second.revision());
        assertEquals(List.of(PANEL), TrayOpening.perforate(PANEL, scan()).toAabbs());
    }

    @Test
    void adjacentParallelAndTouchingLinesDoNotPierceTheWall() {
        var a = new Vec3(0, .5, .5);
        var touch = new Vec3(X, .5, .5);
        add(a, touch);
        add(touch, new Vec3(X, 1, .5));
        add(a, touch, new Vec3(0, .75, .5));
        add(new Vec3(0, .5, .8), new Vec3(1, .5, .8));
        add(new Vec3(0, .5, .5), new Vec3(.625, .5, .5));
        assertTrue(scan().isEmpty());
    }

    @Test
    void angledHoleAccountsForProjectedRadiusAndPanelThickness() {
        add(new Vec3(X - .25, .25, .5), new Vec3(X + .25, .75, .5));
        var opening = scan().getFirst();
        assertEquals(new Vec3(X, .5, .5), opening.centre());
        assertEquals(.5 + .125 * Math.sqrt(2) + .03125, opening.cutout().maxY, 1e-12);
        assertEquals(.625, opening.cutout().maxZ);
    }
}
