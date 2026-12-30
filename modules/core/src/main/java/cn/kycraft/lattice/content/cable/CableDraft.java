package cn.kycraft.lattice.content.cable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** A placement preview. Each selection owns all sections it generated, including automatic bends. */
public final class CableDraft {
    private final CableNetwork network;
    private final ArrayList<Section> route = new ArrayList<>();
    private final ArrayDeque<Integer> selections = new ArrayDeque<>();

    /** Uses the supplied network to resolve shared sections without occupying them. */
    public CableDraft(CableNetwork network) {
        this.network = network;
    }

    /** Appends one selection atomically. A discontinuity leaves the last valid draft intact. */
    public CablePath append(Section first, Section... remaining) {
        int size = route.size();
        route.add(first);
        try {
            route.addAll(List.of(remaining));
            var path = network.preview(route);
            selections.push(size);
            return path;
        } catch (RuntimeException e) {
            route.subList(size, route.size()).clear();
            throw e;
        }
    }

    /** Removes the last selection. Returns false when there is nothing to undo. */
    public boolean undo() {
        if (selections.isEmpty()) return false;
        route.subList(selections.pop(), route.size()).clear();
        return true;
    }

    /** Returns a snapshot for preview or installation. Installation checks current slot occupancy. */
    public List<Section> route() {
        return List.copyOf(route);
    }
}
