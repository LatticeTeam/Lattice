package cn.kycraft.lattice.content.line;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EndFlagTest {
    @Test
    void eachEndUsesItsOwnLocalTangentAndDistance() {
        var points = List.of(Vec3.ZERO, new Vec3(.01, 0, 0), new Vec3(.01, 0, .4), new Vec3(.01, -.25, .4));
        var first = EndFlag.at(points, true, .0034);
        var last = EndFlag.at(points, false, .0034);
        assertEquals(EndFlag.OFFSET - .01, first.mount().z, 1e-9);
        assertEquals(-.25 + EndFlag.OFFSET, last.mount().y, 1e-9);
        assertTrue(first.centre().y > first.mount().y);
        assertTrue(last.centre().x > last.mount().x);
        assertEquals(first, EndFlag.at(points.reversed(), false, .0034));
        assertEquals(last, EndFlag.at(points.reversed(), true, .0034));
    }

    @Test
    void bothFacesCanBePickedUpToTheActualEdgeAndOnlyWithinReach() {
        var flag = EndFlag.at(List.of(Vec3.ZERO, new Vec3(0, 0, -1)), true, .0015);
        var eye = flag.centre().add(0, 0, 1);
        var behind = flag.centre().add(0, 0, -1);
        assertTrue(flag.pick(eye, behind).isPresent());
        assertTrue(flag.pick(behind, eye).isPresent());
        assertTrue(flag.pick(eye, flag.centre().add(0, 0, .01)).isEmpty());
        var offset = flag.right().scale(EndFlag.WIDTH * .5 + .0001);
        assertTrue(flag.pick(eye.add(offset), behind.add(offset)).isEmpty());
    }
}
