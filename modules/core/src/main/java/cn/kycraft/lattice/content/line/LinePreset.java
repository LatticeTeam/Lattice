package cn.kycraft.lattice.content.line;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * One slot's construction-time recipe. Hosts choose a default or an item override when placing
 * a carrier. Only the resulting installations are saved, so an emptied slot stays empty.
 */
public record LinePreset(int slot, Mode mode, Function<List<Section>, Line> factory) {
    /** The lifetime of the supplied insert relative to its carrier. */
    public enum Mode {
        /** Leave this slot available for later threading. Omitted slots are also empty. */
        EMPTY,
        /** Install a normal, independently replaceable line. */
        REMOVABLE,
        /** Keep the insert attached for the lifetime of this carrier. */
        FIXED
    }

    /** Slots are zero-based. Factories must return fresh lines along the supplied route without side effects. */
    public LinePreset {
        Objects.requireNonNull(mode);
        if (slot < 0 || (mode == Mode.EMPTY) != (factory == null))
            throw new IllegalArgumentException("Supply a factory only for populated slots");
    }

    /** Explicitly overrides a slot's usual insert with empty space. */
    public static LinePreset empty(int slot) {
        return new LinePreset(slot, Mode.EMPTY, null);
    }

    Line create(Line carrier, double length) {
        List<Section> route = List.of(new Section.Pass(carrier.id(), 0, length, slot));
        Line insert = factory.apply(route);
        if (insert.fixed() || !route.equals(insert.route()))
            throw new IllegalArgumentException("Insert must follow the supplied route");
        return mode == Mode.FIXED ? insert.fastened() : insert;
    }
}
