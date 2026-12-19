package dev.letitwalkautopilot.ant;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Walks straight at a target over any surface, without planning a path. Each tick the mob moves along the surface
 * it is on, in the direction of the target as seen on that surface. A wall in the way is climbed (the mob turns onto
 * it at the corner), and at the edge of the surface it goes around the edge onto the side face. Water, lava and
 * harmful blocks are treated as walls it cannot climb (see {@link SurfacePath#open} and
 * {@link SurfacePath#standable}). All coordinates are in the frame's space (world or a Sable plot).
 */
public final class SurfaceWalker {
    /** The result of one tick: where the mob is now, its up and forward, and whether it could not move at all. */
    public record Step(Vec3 pos, Direction up, Vec3 forward, boolean blocked) {
    }

    private static final double PROBE = 0.2;
    private static final double SKIN = 0.05;

    private SurfaceWalker() {
    }

    public static Step step(Level level, Vec3 pos, Direction up, Vec3 forward, Vec3 target, double speed) {
        Vec3 n = Vec3.atLowerCornerOf(up.getNormal());
        Vec3 d = target.subtract(pos);
        Vec3 flat = d.subtract(n.scale(d.dot(n)));
        if (flat.lengthSqr() < 0.05 * 0.05) {
            // Straight through the surface (behind a wall or under the floor): this way cannot get there.
            return new Step(pos, up, forward, d.length() > 1.5);
        }
        Vec3 dir = flat.normalize();

        // Move one tangent axis at a time, the larger one first, like block collision does.
        Direction[] axes = new Direction[2];
        double[] amounts = new double[2];
        int count = 0;
        for (Direction.Axis axis : Direction.Axis.values()) {
            if (axis == up.getAxis()) {
                continue;
            }
            double c = dir.get(axis);
            axes[count] = Direction.fromAxisAndDirection(axis,
                    c >= 0 ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE);
            amounts[count] = Math.abs(c) * speed;
            count++;
        }
        if (amounts[1] > amounts[0]) {
            Direction t = axes[0];
            axes[0] = axes[1];
            axes[1] = t;
            double a = amounts[0];
            amounts[0] = amounts[1];
            amounts[1] = a;
        }

        boolean moved = false;
        for (int i = 0; i < 2; i++) {
            if (amounts[i] < 1e-4) {
                continue;
            }
            Direction t = axes[i];
            Vec3 tv = Vec3.atLowerCornerOf(t.getNormal());
            Vec3 next = pos.add(tv.scale(amounts[i]));

            // A wall ahead: climb onto it at the corner, if it can be stood on.
            BlockPos ahead = BlockPos.containing(next.add(tv.scale(PROBE)).add(n.scale(SKIN)));
            if (!SurfacePath.open(level, ahead)) {
                if (SurfacePath.standable(level, ahead, t.getOpposite())) {
                    Vec3 corner = withAxis(pos, t.getAxis(), facePlane(ahead, t.getOpposite()));
                    return new Step(corner, t.getOpposite(), turned(dir, t.getOpposite(), n), false);
                }
                continue;   // blocked this way; try the other axis
            }

            // Still on the surface: just move.
            BlockPos support = BlockPos.containing(next.subtract(n.scale(SKIN)));
            if (SurfacePath.standable(level, support, up)) {
                pos = next;
                moved = true;
                continue;
            }

            // Past the edge: go around it onto the side of the block we are on.
            BlockPos current = BlockPos.containing(pos.subtract(n.scale(SKIN)).subtract(tv.scale(SKIN)));
            if (SurfacePath.standable(level, current, t)) {
                Vec3 edge = withAxis(pos, t.getAxis(), facePlane(current, t));
                return new Step(edge, t, turned(dir, t, n.scale(-1)), false);
            }
            // Nothing to go onto that way.
        }
        return new Step(pos, up, dir, !moved);
    }

    /** The coordinate, along the face's axis, of the plane of a block's face. */
    private static double facePlane(BlockPos pos, Direction face) {
        int c = pos.get(face.getAxis());
        return face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? c + 1 : c;
    }

    private static Vec3 withAxis(Vec3 v, Direction.Axis axis, double value) {
        return switch (axis) {
            case X -> new Vec3(value, v.y, v.z);
            case Y -> new Vec3(v.x, value, v.z);
            case Z -> new Vec3(v.x, v.y, value);
        };
    }

    /** Forward on the new surface: the old direction laid onto it, or {@code fallback} when that is straight into it. */
    private static Vec3 turned(Vec3 dir, Direction newUp, Vec3 fallback) {
        Vec3 n = Vec3.atLowerCornerOf(newUp.getNormal());
        Vec3 f = dir.subtract(n.scale(dir.dot(n)));
        return f.lengthSqr() < 1e-4 ? fallback.normalize() : f.normalize();
    }
}
