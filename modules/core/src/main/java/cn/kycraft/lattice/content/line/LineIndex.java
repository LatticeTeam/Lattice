package cn.kycraft.lattice.content.line;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;

final class LineIndex {
    private final Map<Long, Set<LineNetwork.Segment>> chunks = new HashMap<>();

    void update(UUID id, LinePath path, double radius, boolean add) {
        List<Vec3> points = path.points();
        for (int i = 1; i < points.size(); i++) {
            var segment = new LineNetwork.Segment(id, points.get(i - 1), points.get(i), path.distanceAt(i - 1), radius);
            cover(segment.a(), segment.b(), radius, key -> {
                if (add) chunks.computeIfAbsent(key, k -> new HashSet<>()).add(segment);
                else {
                    var bucket = chunks.get(key);
                    if (bucket != null && bucket.remove(segment) && bucket.isEmpty()) chunks.remove(key);
                }
            });
        }
    }

    private static void cover(Vec3 a, Vec3 b, double radius, LongConsumer visitor) {
        if (radius == 0) {
            // A rounded crossing can fall just before its boundary. The open interval's
            // midpoint identifies the cell without reconstructing either crossing.
            visitor.accept(ChunkPos.asLong(Grid.chunk(a.x), Grid.chunk(a.z)));
            Grid.walk(a, b, 16, (from, to) -> {
                Vec3 p = a.lerp(b, (from + to) * .5);
                visitor.accept(ChunkPos.asLong(Grid.chunk(p.x), Grid.chunk(p.z)));
                if (to < 1 && (a.x < b.x) != (a.z < b.z)) {
                    // At an exact corner the point itself can belong to neither open interval.
                    Vec3 corner = a.lerp(b, to);
                    double x = Math.rint(corner.x / 16), z = Math.rint(corner.z / 16);
                    if (Math.abs(corner.x - x * 16) < 1e-8 && Math.abs(corner.z - z * 16) < 1e-8)
                        visitor.accept(ChunkPos.asLong((int) x, (int) z));
                }
            });
            visitor.accept(ChunkPos.asLong(Grid.chunk(b.x), Grid.chunk(b.z)));
            return;
        }
        Grid.walk(a, b, 16, (from, to) -> {
            Vec3 p = a.lerp(b, from), q = a.lerp(b, to);
            int x0 = Grid.chunk(Math.min(p.x, q.x) - radius), x1 = Grid.chunk(Math.max(p.x, q.x) + radius);
            int z0 = Grid.chunk(Math.min(p.z, q.z) - radius), z1 = Grid.chunk(Math.max(p.z, q.z) + radius);
            for (int x = x0; x <= x1; x++)
                for (int z = z0; z <= z1; z++)
                    visitor.accept(ChunkPos.asLong(x, z));
        });
    }

    Set<LineNetwork.Segment> query(Vec3 a, Vec3 b, double radius) {
        Set<LineNetwork.Segment> result = new HashSet<>();
        var bounds = new AABB(a, b).inflate(radius);
        cover(a, b, radius, key -> {
            var bucket = chunks.get(key);
            if (bucket == null) return;
            for (var s : bucket) {
                var box = bounds.inflate(s.radius() + 1e-8);
                if (Grid.intersects(box, s.a(), s.b()))
                    result.add(s);
            }
        });
        return result;
    }

    Set<UUID> inChunk(long chunk) {
        var bucket = chunks.get(chunk);
        if (bucket == null) return Set.of();
        var result = new HashSet<UUID>();
        for (var segment : bucket) result.add(segment.id());
        return Set.copyOf(result);
    }

    int size() {
        return chunks.size();
    }
}
