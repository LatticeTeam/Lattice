package cn.kycraft.lattice.content.line;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** One directed part of an installation. Adjacent sections share a physical endpoint. */
public sealed interface Section {
    /** Stable name of a physical support. Several runs may share it without connecting their cores. */
    record Anchor(UUID support, String name) {
        /** The host supplies the support identity and a name local to that support. */
        public Anchor {
            Objects.requireNonNull(support);
            if (name.isBlank()) throw new IllegalArgumentException("Empty anchor name");
        }
    }

    /**
     * Fixed centreline in dimension coordinates. Extensions can supply any namespaced
     * shape type and their own baked geometry. Points include both endpoints.
     */
    record Run(ResourceLocation shape, List<Vec3> points, Optional<Anchor> start, Optional<Anchor> end)
            implements Section {
        /** Creates a run with fixed world endpoints. */
        public Run(ResourceLocation shape, List<Vec3> points) {
            this(shape, points, Optional.empty(), Optional.empty());
        }

        /** Binds the two endpoint samples to named supports, retaining the measured geometry. */
        public Run anchored(Anchor start, Anchor end) {
            return new Run(shape, points, Optional.of(start), Optional.of(end));
        }

        /** Requires a finite polyline with positive segment lengths. */
        public Run {
            Objects.requireNonNull(shape);
            Objects.requireNonNull(start);
            Objects.requireNonNull(end);
            points = List.copyOf(points);
            if (points.size() < 2) throw new IllegalArgumentException("A run needs two endpoints");
            points.forEach(Grid::checkPoint);
            for (int i = 1; i < points.size(); i++) {
                double length = points.get(i - 1).distanceTo(points.get(i));
                if (!Double.isFinite(length) || length <= 0) throw new IllegalArgumentException("Invalid run segment");
            }
        }
    }

    /**
     * Reference to a shared route, measured in blocks from its start. A decreasing
     * interval traverses the carrier backwards. Each slot holds one line at a time
     * over a positive length. Adjacent intervals can reuse the same slot. A host may
     * translate the entire interval by a fixed world-space offset in blocks to arrange
     * parallel strands. This preserves every material distance, even in reverse.
     */
    record Pass(UUID carrier, double from, double to, int slot, Vec3 offset) implements Section {
        /** Uses the carrier centreline without a lateral offset. */
        public Pass(UUID carrier, double from, double to, int slot) {
            this(carrier, from, to, slot, Vec3.ZERO);
        }

        List<Vec3> samples(LinePath path, double start, double end) {
            var result = path.slice(start, end);
            if (offset.equals(Vec3.ZERO)) return result;
            return result.stream().map(point -> point.add(offset)).toList();
        }

        /** Range and capacity are checked against the owning network. */
        public Pass {
            Objects.requireNonNull(carrier);
            Grid.checkPoint(offset);
            if (!Double.isFinite(from) || !Double.isFinite(to) || from < 0 || to < 0 || from == to || slot < 0)
                throw new IllegalArgumentException("Invalid carrier interval");
        }

        /** True when both passes occupy a positive length of the same slot on the same line. */
        public boolean overlaps(Pass other) {
            return carrier.equals(other.carrier) && slot == other.slot
                    && Math.min(from, to) < Math.max(other.from, other.to)
                    && Math.min(other.from, other.to) < Math.max(from, to);
        }
    }
}
