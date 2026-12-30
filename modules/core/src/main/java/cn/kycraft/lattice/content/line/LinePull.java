package cn.kycraft.lattice.content.line;

import cn.kycraft.lattice.content.line.Line.Port;
import cn.kycraft.lattice.content.line.Section.Pass;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.UUID;

/**
 * Finds a shortest free path between whole line ends or taps, following physical joints.
 * Searches saved geometry on the network's thread. A crossing alone creates no branch.
 */
public final class LinePull {
    private record Step(Port port, double length, Step previous, Pass pass) {}

    private final LineNetwork network;
    private final Map<Port, Double> best = new HashMap<>();
    private final PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingDouble(Step::length)
            .thenComparing(step -> step.port.owner()));

    private LinePull(LineNetwork network) {
        this.network = network;
    }

    /**
     * Returns ordered sections without changing the network or reserving space.
     * A host may check the measured length before installing a line with two loose ends.
     * Empty means no continuous free route exists.
     */
    public static Optional<List<Section>> route(LineNetwork network, Port sender, Port receiver) {
        return new LinePull(network).search(sender, receiver);
    }

    private Optional<List<Section>> search(Port sender, Port receiver) {
        offer(new Step(sender, 0, null, null));
        while (!queue.isEmpty()) {
            Step step = queue.remove();
            if (step.length > best.get(step.port)) continue;
            if (step.port.equals(receiver) && step.length > 0) {
                List<Section> result = new ArrayList<>();
                for (Step item = step; item != null; item = item.previous)
                    if (item.pass != null) result.add(item.pass);
                Collections.reverse(result);
                return Optional.of(List.copyOf(result));
            }
            UUID id = network.owner(step.port).orElse(null);
            if (id == null) continue;
            Line line = network.line(id);
            if (line.slots() == 0 || network.inlineTerminal(step.port)) continue;
            double from = distance(line, step.port);
            Vec3 position = network.path(id).at(from);
            network.mate(step.port).ifPresent(mate -> network.owner(mate).ifPresent(other -> {
                Line target = network.line(other);
                if (target.slots() > 0 &&
                        network.path(other).at(distance(target, mate)).distanceToSqr(position) <= 1e-16)
                    offer(new Step(mate, step.length, step, null));
            }));
            var occupancy = network.members(id);
            line.routeEnds().forEach(end -> {
                Port port = end.port();
                double to = distance(line, port);
                if (from == to) {
                    offer(new Step(port, step.length, step, null));
                    return;
                }
                for (int slot = 0; slot < line.slots(); slot++) {
                    var pass = new Pass(id, from, to, slot);
                    if (line.attachments().stream().anyMatch(f -> f.slot() == pass.slot()
                            && Math.min(from, to) < f.to() && Math.max(from, to) > f.from())) continue;
                    if (occupancy.values().stream().flatMap(List::stream).anyMatch(pass::overlaps)) continue;
                    offer(new Step(port, step.length + Math.abs(to - from), step, pass));
                    break;
                }
            });
        }
        return Optional.empty();
    }

    private void offer(Step step) {
        if (best.getOrDefault(step.port, Double.POSITIVE_INFINITY) <= step.length) return;
        best.put(step.port, step.length);
        queue.add(step);
    }

    private double distance(Line line, Port port) {
        if (line.a().port().equals(port)) return 0;
        if (line.b().port().equals(port)) return network.path(line.id()).length();
        for (var item : line.attachments())
            if (item.tap().isPresent() && item.tap().get().port().equals(port)) return item.distance();
        throw new IllegalStateException("Unknown interface on line " + line.id());
    }
}
