package cn.kycraft.lattice.content.line.client;

import cn.kycraft.lattice.content.line.Label;
import cn.kycraft.lattice.content.line.LineView;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class LineInstanceCacheTest {
    private final Vec3 origin = new Vec3(29_999_000, 128, -29_999_000);
    private final LineInstanceCache.Builder builder = new LineInstanceCache.Builder(origin, pos -> 0x00f000c0);
    private final DefaultLineRenderer.Mesh mesh = new DefaultLineRenderer.Mesh(builder);

    @Test
    void readsAColumnMajorMatrixStoreWithIndependentLightAndBufferPosition() {
        var store = FloatBuffer.allocate(35).position(3);
        var pose = new Matrix4f().translation(.0034f, .02f, 1).rotateY(1.1f).scale(.005f, .01f, .016f);
        store.put(3, pose.get(new float[16]));
        store.put(19, new Matrix4f().translation(0, .8f, .9f).get(new float[16]));
        mesh.instances(LineModel.BOX, origin, store, new int[]{11, 5}, 0x234567);
        assertEquals(3, store.position());
        store.put(3, 200);
        var cache = new LineInstanceCache(builder);
        assertEquals(2, cache.size());
        assertEquals(0x00b000b0, cache.light(0));
        assertEquals(0x00500050, cache.light(1));
        assertEquals(0x234567, cache.colour(0));
        assertSame(cache, cache.relight(pos -> 0, new BlockPos.MutableBlockPos()));
        assertTrue(pose.equals(cache.transform(0, origin, new Matrix4f()), 1e-7f));
        assertThrows(IllegalArgumentException.class,
                () -> mesh.instances(LineModel.TUBE, origin, store, new int[]{1}, 0));
    }

    @Test
    void sharedUnitMeshesHaveOutwardNonDegenerateFaces() {
        for (var shape : LineModel.values()) {
            for (int i = 0; i < shape.vertexCount(); i += 4) {
                var a = vertex(shape, i);
                var b = vertex(shape, i + 1);
                var c = vertex(shape, i + 2);
                var d = vertex(shape, i + 3);
                var n = new Vec3(shape.component(i, 3), shape.component(i, 4), shape.component(i, 5));
                assertTrue(b.subtract(a).cross(c.subtract(a)).dot(n) > 0);
                assertTrue(c.subtract(a).cross(d.subtract(a)).dot(n) > 0);
                assertTrue(a.subtract(.5, .5, .5).dot(n) > 0);
            }
        }
    }

    private static Vec3 vertex(LineModel shape, int i) {
        return new Vec3(shape.component(i, 0), shape.component(i, 1), shape.component(i, 2));
    }

    @Test
    void mergesCollinearRunsWithoutFoldingBacktrackingOrExtendingEnds() {
        var p = origin.add(0, 1, 0);
        mesh.tube(List.of(origin, p, p, origin.add(0, 3, 0), p), .0015, 0xffcd11);
        var cache = new LineInstanceCache(builder);
        assertEquals(2, cache.size());
        assertEquals(LineModel.TUBE, cache.model(0));
        assertEquals(0x00f000c0, cache.light(1));
        var cursor = new BlockPos.MutableBlockPos();
        assertSame(cache, cache.relight(pos -> 0x00f000c0, cursor));
        var changed = cache.relight(pos -> 0x00200030, cursor);
        assertEquals(0x00200030, changed.light(1));
        assertEquals(0x00f000c0, cache.light(1));
        assertEquals(cache.transform(1, origin, new Matrix4f()), changed.transform(1, origin, new Matrix4f()));
        assertEquals(0, cache.transform(0, origin, new Matrix4f()).transformPosition(.5f, .5f, 0, new Vector3f()).y, 1e-6);
        assertEquals(1, cache.transform(1, origin, new Matrix4f()).transformPosition(.5f, .5f, 1, new Vector3f()).y, 1e-6);
        assertEquals(.003, cache.bounds().getXsize(), 1e-8);
    }

    @Test
    void longSpanHasBoundedSamplingAndPreservesThinCrossSectionNearTheBorder() {
        mesh.tube(List.of(origin, origin.add(30, 40, 0), origin.add(300, 400, 0)), .0015, 1);
        var cache = new LineInstanceCache(builder);
        assertEquals(64, cache.size());
        assertEquals(.003, cache.bounds().getZsize(), 1e-8);
        var m = cache.transform(63, origin.add(300, 400, 0), new Matrix4f());
        assertEquals(0, m.transformPosition(.5f, .5f, 1, new Vector3f()).length(), 1e-5);
    }

    @Test
    void socketAndPlugUseBothSharedModelsAndSeparateOccupancyStates() {
        var renderer = new DefaultInterfaceRenderer(.017, .013, 0x1449ff);
        var type = Optional.of(ResourceLocation.parse("test:rj45"));
        var normal = new Vec3(0, 0, 1);
        renderer.socket(new LineView.Mark(LineView.Kind.SOCKET, origin, normal, Label.EMPTY, type, false), mesh);
        renderer.socket(new LineView.Mark(LineView.Kind.SOCKET, origin, normal, Label.EMPTY, type, true), mesh);
        var plug = new LineView.Mark(LineView.Kind.B, origin, normal, Label.EMPTY, type, true);
        renderer.plug(plug, mesh);
        assertTrue(renderer.pick(plug, origin.add(.007, 0, .5), origin.add(.007, 0, 0)).isPresent());
        assertTrue(renderer.pick(plug, origin.add(.015, 0, .5), origin.add(.015, 0, 0)).isEmpty());
        var cache = new LineInstanceCache(builder);
        assertNotEquals(cache.colour(2), cache.colour(5));
        assertEquals(LineModel.BOX, cache.model(6));
        assertEquals(LineModel.TUBE, cache.model(cache.size() - 1));
    }

    @Test
    void prefersOnlyAvailableHigherPriorityBackends() {
        class Probe implements LineRenderBackend {
            boolean enabled;
            @Override public int priority() { return 100; }
            @Override public boolean available(ClientLevel level) { return enabled; }
            @Override public void add(LineInstanceCache batch) {}
            @Override public void remove(LineInstanceCache batch) {}
            @Override public void render(RenderLevelStageEvent event) {}
            @Override public void clear() {}
        }
        var backend = new Probe();
        LineRenderers.registerBackend(backend);
        assertTrue(LineRenderers.select(null) instanceof OpenGlLineBackend);
        backend.enabled = true;
        assertSame(backend, LineRenderers.select(null));
        backend.enabled = false;
        assertTrue(LineRenderers.select(null) instanceof OpenGlLineBackend);
    }
}
