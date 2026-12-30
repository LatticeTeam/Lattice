package cn.kycraft.lattice.content.line;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LineChunkTest {
    @Test void cornerAndNegativeCoordinatesCountOnlyPositiveLengths() {
        var path = new LinePath(List.of(new Vec3(16, 2, -16), new Vec3(0, 1, 0), new Vec3(-16, 0, 16)));
        var ranges = path.chunkIntervals();
        assertEquals(2, ranges.size());
        assertEquals(ChunkPos.asLong(0, -1), ranges.getFirst().chunk());
        assertEquals(ChunkPos.asLong(-1, 0), ranges.getLast().chunk());
        assertEquals(path.length() / 2, ranges.getFirst().to());
        assertEquals(ranges.getFirst().to(), ranges.getLast().from());
        assertEquals(path.length(), ranges.getLast().to());
    }

    @Test void adjacentSamplesMergeButReturningToTheSameChunkCreatesAnotherVisit() {
        var path = new LinePath(List.of(Vec3.ZERO, new Vec3(0, 2, 0), new Vec3(18, 2, 0), new Vec3(10, 2, 0)));
        assertEquals(List.of(new LinePath.ChunkInterval(0, 0, 18),
                new LinePath.ChunkInterval(ChunkPos.asLong(1, 0), 18, 22),
                new LinePath.ChunkInterval(0, 22, 28)), path.chunkIntervals());
    }

    @Test void wideWireAppearsInBothBucketsButItsCentrelineHasOneOwner() {
        var net = new LineNetwork();
        var type = ResourceLocation.parse("test:wire");
        var line = Line.create(type, .1, List.of(new Section.Run(type, List.of(Vec3.ZERO, new Vec3(8, 0, 0)))));
        net.install(line);
        var ids = net.linesInChunk(ChunkPos.asLong(0, -1));
        assertEquals(Set.of(line.id()), ids);
        assertEquals(Set.of(line.id()), net.linesInChunk(0));
        assertEquals(List.of(new LinePath.ChunkInterval(0, 0, 8)), net.path(line.id()).chunkIntervals());
        net.remove(line.id(), line.revision());
        assertTrue(net.linesInChunk(0).isEmpty());
        assertEquals(Set.of(line.id()), ids);
    }
}
