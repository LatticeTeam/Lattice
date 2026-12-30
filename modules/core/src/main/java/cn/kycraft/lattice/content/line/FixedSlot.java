package cn.kycraft.lattice.content.line;

import cn.kycraft.lattice.content.line.Line.Attachment;
import cn.kycraft.lattice.content.line.Line.End;
import cn.kycraft.lattice.content.line.LineNetwork.Link;
import cn.kycraft.lattice.content.line.Section.Pass;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Edits pieces in carrier coordinates. Every gap has exactly one two-ended fitting. */
final class FixedSlot {
    private FixedSlot() {}

    static Pass interval(Line piece) {
        return (Pass) piece.route().getFirst();
    }

    static List<Line> split(Line wire, Attachment device) {
        var pass = interval(wire);
        if (!(pass.from() < device.from() && device.from() < device.to() && device.to() < pass.to()))
            throw new IllegalArgumentException("Attachment must fit inside one fixed piece");
        var left = new ArrayList<Attachment>();
        var right = new ArrayList<Attachment>();
        for (var tag : wire.attachments()) {
            double station = pass.from() + tag.distance();
            if (station < device.from()) left.add(tag);
            else if (station > device.to()) right.add(tag.at(station - device.to()));
            else throw new IllegalArgumentException("Attachment would cover an existing fitting");
        }
        return List.of(
                wire.edit(List.of(new Pass(pass.carrier(), pass.from(), device.from(), pass.slot())), left)
                        .withEnds(wire.a(), End.bare()),
                new Line(UUID.randomUUID(), 0, wire.type(), wire.radius(), 0,
                        List.of(new Pass(pass.carrier(), device.to(), pass.to(), pass.slot())),
                        End.bare(), wire.b(), wire.label(), right, wire.data(), true, wire.hideContents()));
    }

    static Line join(Line left, Line right) {
        if (!left.type().equals(right.type()) || left.radius() != right.radius()
                || !left.data().equals(right.data()) || !left.label().equals(right.label()))
            throw new IllegalStateException("Cannot discard different piece specifications");
        var a = interval(left);
        var b = interval(right);
        var tags = new ArrayList<>(left.attachments());
        for (var tag : right.attachments()) tags.add(tag.at(tag.distance() + (b.from() - a.from())));
        return left.edit(List.of(new Pass(a.carrier(), a.from(), b.to(), a.slot())), tags)
                .withEnds(left.a(), right.b());
    }

    // A rigid fitting keeps its length as the host changes shape. Its centre follows the host.
    static Pass reshape(Pass pass, Line old, Line moved, double length) {
        double start = 0, end = length;
        for (int i = 0; i < old.attachments().size(); i++) {
            var tag = old.attachments().get(i);
            if (tag.slot() != pass.slot()) continue;
            var next = moved.attachments().get(i);
            if (pass.from() == tag.to()) start = next.to();
            if (pass.to() == tag.from()) end = next.from();
        }
        if (start >= end) throw new IllegalArgumentException("No room for attached equipment");
        return new Pass(old.id(), start, end, pass.slot());
    }

    // Reconstruct the two joints per fitting from the validated layout, including on reload.
    static void validate(Line carrier, int slot, double length, List<Line> pieces, Consumer<Link> joint) {
        var fittings = carrier.attachments().stream().filter(f -> f.slot() == slot)
                .sorted(Comparator.comparingDouble(Attachment::distance)).toList();
        if (slot >= carrier.slots() || pieces.size() != fittings.size() + 1)
            throw new IllegalArgumentException("Missing fixed conductor");
        pieces.sort(Comparator.comparingDouble(line -> interval(line).from()));
        for (int i = 0; i < pieces.size(); i++) {
            Line piece = pieces.get(i);
            Pass pass = interval(piece);
            double start = i == 0 ? 0 : fittings.get(i - 1).to();
            double end = i == fittings.size() ? length : fittings.get(i).from();
            if (start >= end || start != pass.from() || end != pass.to() || !pass.offset().equals(Vec3.ZERO))
                throw new IllegalArgumentException("Fixed pieces and fittings must cover the slot in order");
            if (i > 0) joint.accept(new Link(fittings.get(i - 1).interfaces().getLast().port(), piece.a().port()));
            if (i < fittings.size()) joint.accept(new Link(fittings.get(i).interfaces().getFirst().port(), piece.b().port()));
        }
    }
}
