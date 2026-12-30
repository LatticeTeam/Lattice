package cn.kycraft.lattice.content.cable;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CableRoutingTest {
    private static final CableRouting.Collision EMPTY = p -> List.of();
    private static final Vec3 START = new Vec3(.25, 0, .5);

    private static List<AABB> terrain(BlockPos p) {
        if (p.getZ() != 0) return List.of();
        if (p.getY() == 3) return List.of(new AABB(p));
        if (p.getY() == -1) return List.of(new AABB(p));
        if (p.getY() != 0) return List.of();
        return switch (p.getX()) {
            case 1 -> List.of(new AABB(1, 0, 0, 2, .5, 1));
            case 2 -> List.of(new AABB(2, 0, 0, 3, .5, 1), new AABB(2.5, .5, 0, 3, 1, 1));
            case 3 -> List.of(new AABB(p));
            default -> List.of();
        };
    }

    @Test
    void followsSlabAndStairBelowBridgeAndAllowsReversal() {
        var run = CableRouting.ground(CableRoutingTest::terrain, START, 3.75, .5, .5, .05);
        assertEquals(List.of(new Vec3(.25, .05, .5), new Vec3(.95, .05, .5), new Vec3(.95, .55, .5),
                new Vec3(2.45, .55, .5), new Vec3(2.45, 1.05, .5), new Vec3(3.75, 1.05, .5)), run.points());
        var back = CableRouting.ground(CableRoutingTest::terrain, new Vec3(3.75, 1, .5), .25, .5, .5, .05);
        for (int i = 0; i < run.points().size(); i++)
            assertEquals(0, run.points().get(i).distanceTo(back.points().reversed().get(i)), 1e-10);
        assertThrows(IllegalArgumentException.class,
                () -> CableRouting.ground(CableRoutingTest::terrain, START, 3.75, .5, .25, .05));
        assertThrows(IllegalArgumentException.class,
                () -> CableRouting.ground(EMPTY, START, 3.75, .5, 1, .05));
    }

    @Test
    void onlySelectedSectionMayPenetrateWallAndUndoIsGrouped() {
        var n = new CableNetwork();
        var draft = new CableDraft(n);
        CableRouting.Collision wall = p -> p.equals(new BlockPos(2, 0, 0)) ? List.of(new AABB(p)) : List.of();
        var a = new Vec3(.5, .5, .5);
        var b = a.add(1, 0, 0);
        var c = a.add(3, 0, 0);
        var d = a.add(4, 0, 0);
        var first = CableRouting.straight(wall, a, b, .05);
        draft.append(first);
        assertThrows(IllegalArgumentException.class, () -> CableRouting.straight(wall, b, c, .05));
        assertThrows(IllegalArgumentException.class, () -> draft.append(CableRouting.conduit(c, d)));
        assertEquals(List.of(first), draft.route());
        assertEquals(4, draft.append(CableRouting.conduit(b, c), CableRouting.straight(wall, c, d, .05)).length());
        assertThrows(IllegalArgumentException.class, () -> CableRouting.straight(wall, d, b, .05));
        var cable = Cable.create(ResourceLocation.parse("test:wire"), .05, List.of(), draft.route());
        n.install(cable);
        assertEquals(CableRouting.straight(EMPTY, b, c, .05).points(), ((Section.Run) cable.route().get(1)).points());
        assertTrue(draft.undo());
        assertEquals(List.of(first), draft.route());
        assertEquals(4, n.path(cable.id()).length());
        assertTrue(draft.undo());
        assertFalse(draft.undo());
    }

    @Test
    void sagUsesActualInstalledLengthAndClearance() {
        var n = new CableNetwork();
        var a = new Vec3(0, 3, .5);
        var b = new Vec3(6, 4, .5);
        var run = CableRouting.suspended(EMPTY, a, b, 7.5, .02, 32);
        var path = n.preview(List.of(run));
        assertEquals(7.5, path.length(), 1e-10);
        assertTrue(path.at(3).y < 3);
        assertEquals(b, run.points().getLast());
        assertThrows(IllegalArgumentException.class, () -> CableRouting.suspended(EMPTY, a, b, 5, .02, 32));
        CableRouting.Collision obstacle = p -> p.getX() == 3 && p.getY() <= 2 ? List.of(new AABB(p)) : List.of();
        assertThrows(IllegalArgumentException.class, () -> CableRouting.suspended(obstacle, a, b, 7.5, .02, 32));
    }

    @Test
    void reversedDiagonalsAndEdgesAreQueryableInBothDirections() {
        var n = new CableNetwork();
        var p = new Vec3(-6000.5, 1, -8000.5);
        var q = new Vec3(-.5, 1, -.5);
        for (var points : List.of(List.of(p, q), List.of(q, p))) {
            var c = Cable.create(ResourceLocation.parse("test:wire"), 0, List.of(), List.of(new Section.Run(
                    ResourceLocation.parse("test:shape"), points)));
            n.install(c);
            assertEquals(876, n.chunkCount());
            assertEquals(1, n.nearby(q, 0).size());
            n.remove(c.id(), 0);
        }
        var boundary = Cable.create(ResourceLocation.parse("test:wire"), .05, List.of(),
                List.of(CableRouting.conduit(new Vec3(-16, 1, 1), new Vec3(-16, 1, 12))));
        n.install(boundary);
        assertEquals(2, n.chunkCount());
        assertEquals(1, n.nearby(new Vec3(-16.01, 1, 5), 0).size());
        assertEquals(1, n.nearby(new Vec3(-15.99, 1, 5), 0).size());
    }
}
