package cn.kycraft.lattice.content.line;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class LinePresetTest {
    private static final ResourceLocation TRAY = ResourceLocation.parse("test:tray");
    private static final ResourceLocation WIRE = ResourceLocation.parse("test:wire");
    private static final LinePreset FIXED = new LinePreset(0, LinePreset.Mode.FIXED,
            route -> Line.create(WIRE, 0, route));
    private final LineStorage storage = new LineStorage();
    private final LineNetwork net = storage.network;

    private static Vec3 x(int x) { return new Vec3(x, 2, 0); }
    private static Section.Run span(int a, int b) { return new Section.Run(TRAY, List.of(x(a), x(b))); }
    private static Line tray(int a, int b) {
        return Line.create(TRAY, .03, List.of(span(a, b))).withSlots(1).enclosed();
    }

    @Test void fixedLineCannotBePulledCutReplacedOrSplicedApartAfterReload() {
        var a = tray(0, 10);
        var b = tray(10, 20);
        var first = net.install(a, List.of(FIXED)).getFirst();
        var second = net.install(b, List.of(FIXED)).getFirst();
        net.connect(first.b().port(), second.a().port());
        var restored = LineStorage.load(storage.save(new CompoundTag(), null), null).network;
        assertEquals(Optional.of(first), restored.fixedInsert(a.id(), 0));
        assertTrue(restored.line(a.id()).hideContents());
        assertTrue(LineView.capture(restored, x(5), 20, WIRE::equals).isEmpty());
        assertThrows(IllegalStateException.class, () -> restored.disconnect(first.b().port()));
        assertThrows(IllegalStateException.class, () -> restored.cut(first.id(), 0, 3, LineNetwork.AtCut.A));
        assertThrows(IllegalStateException.class, () -> restored.remove(first.id(), 0));
        assertThrows(IllegalStateException.class, () -> restored.update(first.edit(
                List.of(new Section.Pass(a.id(), 2, 6, 0)), List.of())));
        assertThrows(IllegalArgumentException.class, () -> restored.install(
                Line.create(WIRE, .01, List.of(new Section.Pass(a.id(), 0, 10, 0)))));
        assertEquals(net.links(), restored.links());
        restored.remove(a.id(), 0);
        assertTrue(restored.find(first.id()).isEmpty());
        assertTrue(restored.mate(second.a().port()).isEmpty());
        assertEquals(Optional.of(second), restored.fixedInsert(b.id(), 0));
    }

    @Test void bothSpansAndTheirFixedLinesMoveTogetherOrNotAtAll() {
        var a = tray(0, 10);
        var b = tray(10, 20);
        var first = net.install(a, List.of(FIXED)).getFirst();
        var second = net.install(b, List.of(FIXED)).getFirst();
        net.connect(first.b().port(), second.a().port());
        var changes = new java.util.ArrayList<LineNetwork.Change>();
        net.observe(changes::add);
        net.reshape(Map.of(a, List.of(span(0, 16)), b, List.of(span(16, 20))));
        assertEquals(1, changes.size());
        assertEquals(4, changes.getFirst().after().size());
        assertEquals(x(16), net.path(first.id()).at(16));
        assertEquals(4, net.path(second.id()).length());
        assertEquals(Optional.of(second.a().port()), net.mate(first.b().port()));
        assertThrows(IllegalStateException.class, () -> net.reshape(Map.of(a, List.of(span(0, 4)))));
        assertEquals(1, changes.size());
    }

    @Test void invalidPresetLeavesNoCarrierAndLoadingDoesNotInstallNewOccupants() {
        assertThrows(IllegalArgumentException.class, () -> net.install(tray(0, 10), List.of(FIXED, FIXED)));
        assertTrue(net.lines().isEmpty());
        var a = tray(0, 10);
        var insert = net.install(a, List.of(new LinePreset(0, LinePreset.Mode.REMOVABLE, FIXED.factory()))).getFirst();
        net.remove(insert.id(), 0);
        var restored = LineStorage.load(storage.save(new CompoundTag(), null), null).network;
        assertTrue(restored.members(a.id()).isEmpty());
        assertTrue(restored.install(tray(10, 20), List.of(LinePreset.empty(0))).isEmpty());
    }
}
