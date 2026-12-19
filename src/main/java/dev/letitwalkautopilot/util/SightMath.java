package dev.letitwalkautopilot.util;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * The walker's main sight only moves the ways its gun swivels let its guns turn, taken together: no swivels keeps it
 * straight ahead, swivels all on one axis let it move only around that axis, swivels on two or more axes leave it
 * free to follow the pilot's look. Shared by the server (turret aim) and the client (the marker).
 */
public final class SightMath {
    public static final int FIXED = 0;
    public static final int ONE_AXIS = 1;
    public static final int FREE = 2;

    private SightMath() {
    }

    /** The sight's direction for a look direction; all vectors in the same (world) space. */
    public static Vec3 constrain(Vec3 look, Vec3 forward, Vec3 axis, int freedom) {
        if (freedom == FREE) {
            return look.normalize();
        }
        if (freedom == ONE_AXIS && axis.lengthSqr() > 1.0e-6) {
            Vec3 a = axis.normalize();
            Vec3 flat = look.subtract(a.scale(look.dot(a)));
            if (flat.lengthSqr() > 1.0e-6) {
                return flat.normalize();
            }
        }
        return forward.normalize();
    }

    /**
     * How far the guns may turn about one axis, from {@code zero} (the way the gun was built): {@code lo} to
     * {@code hi} radians, by the right-hand rule about {@code axis}. Infinite ends are free. In the body's space.
     */
    public record Arc(Vec3 axis, Vec3 zero, float lo, float hi) {
        public boolean free() {
            return Float.isInfinite(lo) && Float.isInfinite(hi);
        }
    }

    /**
     * Swivels on the same axis together: the sight may go wherever any of them can. A free swivel frees its axis.
     * The result has one arc per axis that has a limit.
     */
    public static List<Arc> merge(List<Arc> arcs) {
        List<Arc> out = new ArrayList<>();
        List<Boolean> freed = new ArrayList<>();
        for (Arc arc : arcs) {
            if (arc.zero().lengthSqr() < 1.0e-6 || arc.axis().lengthSqr() < 1.0e-6) {
                continue;
            }
            Vec3 a = arc.axis().normalize();
            int found = -1;
            for (int i = 0; i < out.size(); i++) {
                if (Math.abs(out.get(i).axis().dot(a)) > 0.95) {
                    found = i;
                    break;
                }
            }
            if (found < 0) {
                out.add(new Arc(a, flat(arc.zero(), a), arc.lo(), arc.hi()));
                freed.add(arc.free());
                continue;
            }
            Arc base = out.get(found);
            if (freed.get(found) || arc.free()) {
                freed.set(found, true);
                continue;
            }
            // Bring this arc onto the merged one's axis and zero, then widen to cover both.
            float lo = arc.lo();
            float hi = arc.hi();
            if (base.axis().dot(a) < 0) {
                float t = lo;
                lo = -hi;
                hi = -t;
            }
            double shift = angle(base.zero(), flat(arc.zero(), base.axis()), base.axis());
            out.set(found, new Arc(base.axis(), base.zero(), (float) Math.min(base.lo(), lo + shift),
                    (float) Math.max(base.hi(), hi + shift)));
        }
        List<Arc> limited = new ArrayList<>();
        for (int i = 0; i < out.size(); i++) {
            if (!freed.get(i)) {
                limited.add(out.get(i));
            }
        }
        return limited;
    }

    /**
     * Keeps a direction (world space) within each arc: where it is outside one, it is turned about that arc's axis to
     * the nearer end. {@code toWorld} turns the arcs' body-space vectors into the world.
     */
    public static Vec3 limit(Vec3 dir, List<Arc> arcs, UnaryOperator<Vec3> toWorld) {
        for (Arc arc : arcs) {
            Vec3 a = toWorld.apply(arc.axis()).normalize();
            Vec3 z = flat(toWorld.apply(arc.zero()), a);
            Vec3 f = flat(dir, a);
            if (z.lengthSqr() < 1.0e-6 || f.lengthSqr() < 1.0e-6) {
                continue;
            }
            double th = angle(z, f, a);
            double lo = arc.lo();
            double hi = arc.hi();
            boolean inside = false;
            for (int k = -1; k <= 1 && !inside; k++) {
                double t = th + k * 2 * Math.PI;
                inside = t >= lo && t <= hi;
            }
            if (inside) {
                continue;
            }
            double toLo = Double.isInfinite(lo) ? Double.POSITIVE_INFINITY : Math.abs(wrap(th - lo));
            double toHi = Double.isInfinite(hi) ? Double.POSITIVE_INFINITY : Math.abs(wrap(th - hi));
            double target = toHi <= toLo ? hi : lo;
            dir = rotate(dir, a, wrap(target - th));
        }
        return dir;
    }

    /** {@code v} with its part along {@code a} removed, normalized (or zero). */
    private static Vec3 flat(Vec3 v, Vec3 a) {
        Vec3 f = v.subtract(a.scale(v.dot(a)));
        return f.lengthSqr() < 1.0e-9 ? Vec3.ZERO : f.normalize();
    }

    /** The angle from {@code from} to {@code to} about {@code a}, by the right-hand rule, in (-pi, pi]. */
    private static double angle(Vec3 from, Vec3 to, Vec3 a) {
        return Math.atan2(a.dot(from.cross(to)), from.dot(to));
    }

    private static Vec3 rotate(Vec3 v, Vec3 a, double ang) {
        double c = Math.cos(ang);
        double s = Math.sin(ang);
        return v.scale(c).add(a.cross(v).scale(s)).add(a.scale(a.dot(v) * (1 - c)));
    }

    private static double wrap(double x) {
        x = (x + Math.PI) % (2 * Math.PI);
        if (x < 0) {
            x += 2 * Math.PI;
        }
        return x - Math.PI;
    }
}
