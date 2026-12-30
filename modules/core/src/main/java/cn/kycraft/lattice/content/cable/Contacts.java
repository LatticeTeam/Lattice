package cn.kycraft.lattice.content.cable;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Continuous sphere against capsule. Split at the two changes in closest feature. */
final class Contacts {
    static List<CableNetwork.Contact> sweep(Set<CableNetwork.Segment> candidates, Vec3 start, Vec3 end, double radius) {
        var contacts = new ArrayList<CableNetwork.Contact>();
        Vec3 velocity = end.subtract(start);
        for (var segment : candidates) {
            Vec3 axis = segment.b().subtract(segment.a());
            Vec3 rel = start.subtract(segment.a());
            double u = rel.dot(axis) / axis.lengthSqr(), du = velocity.dot(axis) / axis.lengthSqr();
            double lo = 0, hi = 1;
            if (du != 0) {
                double t0 = -u / du, t1 = (1 - u) / du;
                lo = Math.clamp(Math.min(t0, t1), 0, 1);
                hi = Math.clamp(Math.max(t0, t1), 0, 1);
            }
            double r = radius + segment.radius();
            if (lo > 0) solve(contacts, segment, rel.subtract(du > 0 ? Vec3.ZERO : axis), velocity, r, 0, lo);
            if (hi > lo) {
                double closest = du == 0 ? Math.clamp(u, 0, 1) : u;
                solve(contacts, segment, rel.subtract(axis.scale(closest)), velocity.subtract(axis.scale(du)), r, lo, hi);
            }
            if (hi < 1) solve(contacts, segment, rel.subtract(du > 0 ? axis : Vec3.ZERO), velocity, r, hi, 1);
        }
        contacts.sort(Comparator.comparing(CableNetwork.Contact::cable).thenComparingDouble(CableNetwork.Contact::enter));
        var merged = new ArrayList<CableNetwork.Contact>();
        for (var window : contacts) {
            if (!merged.isEmpty()) {
                var prev = merged.getLast();
                if (prev.cable().equals(window.cable()) && prev.leave() >= window.enter()) {
                    merged.set(merged.size() - 1, new CableNetwork.Contact(prev.cable(), prev.enter(),
                            Math.max(prev.leave(), window.leave())));
                    continue;
                }
            }
            merged.add(window);
        }
        merged.sort(Comparator.comparingDouble(CableNetwork.Contact::enter));
        return List.copyOf(merged);
    }

    private static void solve(List<CableNetwork.Contact> result, CableNetwork.Segment segment,
                              Vec3 origin, Vec3 velocity, double radius, double lo, double hi) {
        double speed2 = velocity.lengthSqr();
        if (speed2 == 0) {
            if (origin.lengthSqr() > radius * radius) return;
        } else {
            double centre = -origin.dot(velocity) / speed2;
            double remaining = radius * radius - origin.add(velocity.scale(centre)).lengthSqr();
            if (remaining < 0) return;
            double half = Math.sqrt(remaining / speed2);
            lo = Math.max(lo, centre - half);
            hi = Math.min(hi, centre + half);
        }
        if (lo <= hi) result.add(new CableNetwork.Contact(segment.id(), lo, hi));
    }
}
