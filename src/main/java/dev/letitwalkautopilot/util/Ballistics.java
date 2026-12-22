package dev.letitwalkautopilot.util;

import net.minecraft.world.phys.Vec3;

/**
 * Shell drop, for shells that fly like Minecraft arrows (each tick: move, keep 99% of their speed, fall 0.05), as the
 * landing dots assume. Gives the point to aim the barrel at so the shell comes down on a target instead of under it.
 */
public final class Ballistics {
    public static final double DRAG = 0.99;
    public static final double GRAVITY = 0.05;
    /**
     * WariumCE shells are Minecraft arrows underneath and fly exactly like them: 99% of their speed kept a tick (60%
     * in water), then a fall of 0.05. Nothing in Warium or this pack's mods changes that. (An earlier in-game fit gave
     * 99.1%, which put long shots about 8% too far: a near-maximum battle cannon shot landed 150-180 m short.)
     */
    public static final double WARIUM_DRAG = DRAG;
    private static final int MAX_TICKS = 1200;
    private static final int TRIES = 6;

    private Ballistics() {
    }

    /**
     * Where to point a gun at {@code muzzle} firing at {@code speed} blocks a tick so its shell passes through
     * {@code target}: the target raised by the drop on the way. The target itself for an unknown speed (0), a target
     * straight above or below, or one out of reach.
     */
    public static Vec3 aimPoint(Vec3 muzzle, Vec3 target, double speed) {
        return aimPoint(muzzle, target, speed, DRAG, GRAVITY);
    }

    /** As {@link #aimPoint(Vec3, Vec3, double)}, for a shell keeping {@code drag} of its speed and falling {@code gravity} a tick. */
    public static Vec3 aimPoint(Vec3 muzzle, Vec3 target, double speed, double drag, double gravity) {
        if (speed <= 0) {
            return target;
        }
        Vec3 flat = new Vec3(target.x - muzzle.x, 0, target.z - muzzle.z);
        double reach = flat.length();
        if (reach < 1.0) {
            return target;
        }
        Vec3 h = flat.scale(1.0 / reach);
        Vec3 aim = target;
        for (int i = 0; i < TRIES; i++) {
            double y = heightAt(muzzle, aim.subtract(muzzle).normalize().scale(speed), h, reach, drag, gravity);
            if (Double.isNaN(y)) {
                return i == 0 ? target : aim;   // does not get that far: keep the best so far
            }
            double error = target.y - y;
            if (Math.abs(error) < 0.05) {
                break;
            }
            aim = aim.add(0, error, 0);
        }
        return aim;
    }

    /** The shell's height when it has gone {@code reach} blocks along {@code h}, or NaN if it never does. */
    private static double heightAt(Vec3 from, Vec3 vel, Vec3 h, double reach, double drag, double gravity) {
        Vec3 pos = from;
        for (int tick = 0; tick < MAX_TICKS; tick++) {
            Vec3 next = pos.add(vel);
            double at = pos.subtract(from).dot(h);
            double nextAt = next.subtract(from).dot(h);
            if (nextAt >= reach) {
                double step = nextAt - at;
                double f = step <= 1.0e-9 ? 0 : (reach - at) / step;
                return pos.y + (next.y - pos.y) * f;
            }
            if (nextAt <= at && vel.y < 0 && pos.y < from.y - 512) {
                return Double.NaN;
            }
            pos = next;
            vel = vel.scale(drag).add(0, -gravity, 0);
        }
        return Double.NaN;
    }

    /**
     * Ticks a shell takes to cover {@code distance} blocks (drag only, as seen from the side), or NaN if it slows
     * down before it gets there.
     */
    public static double flightTicks(double distance, double speed) {
        return flightTicks(distance, speed, DRAG);
    }

    /** As {@link #flightTicks(double, double)}, for a shell keeping {@code drag} of its speed each tick. */
    public static double flightTicks(double distance, double speed, double drag) {
        if (speed <= 0) {
            return Double.NaN;
        }
        if (drag >= 0.99999) {
            return distance / speed;
        }
        double share = distance * (1 - drag) / speed;
        if (share >= 1) {
            return Double.NaN;
        }
        return Math.log(1 - share) / Math.log(drag);
    }
}
