package cn.kycraft.lattice.content.cable;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Shared path with a fixed number of independent slots. A duct, open tray or tied group
 * may carry other bundles. Slots follow the same centreline in this layout.
 */
public record Bundle(UUID id, int slots, List<Section> route) {
    /** Slot indices run from zero to slots minus one. */
    public Bundle {
        Objects.requireNonNull(id);
        route = List.copyOf(route);
        if (slots < 1 || route.isEmpty()) throw new IllegalArgumentException("A bundle needs slots and a path");
    }
}
