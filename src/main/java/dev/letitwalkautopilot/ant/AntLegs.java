package dev.letitwalkautopilot.ant;

import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Procedural legs for the Courier Ant (client side only).
 * <p>
 * Each foot stays planted where it landed until the body has moved too far from it, then it steps to a new spot
 * found by a ray cast along the ant's "down", so the feet follow floors, walls and ceilings. The legs move in two
 * alternating groups of three (a tripod gait), like a real insect. The renderer bends each leg to reach its foot.
 */
public final class AntLegs {
    /**
     * Leg layout in model space (pixels, Minecraft entity model axes: x left, y down, z backwards), from the
     * Blockbench model. Per leg: hip x, hip z, side (+1 left, -1 right), rest splay along z.
     */
    public static final double[][] LEGS = {
            // fr, mr, br, fl, ml, bl
            {2.5, -4.5, 1, -2.5}, {2.5, -1.5, 1, 0}, {3.0, 1.5, 1, 2.5},
            {-2.5, -4.5, -1, -2.5}, {-2.5, -1.5, -1, 0}, {-3.0, 1.5, -1, 2.5},
    };
    public static final double HIP_Y = 19.5;
    public static final double UPPER = 2;
    public static final double LOWER = 7;
    /** How far out from the hip the foot rests, in pixels. */
    public static final double REST_REACH = 6;
    /** Tripod gait: legs 0, 2 and 4 step together, then 1, 3 and 5. */
    private static final int[] GROUP = {0, 1, 0, 1, 0, 1};

    private static final double STEP_DISTANCE = 0.22;
    private static final int STEP_TICKS = 3;
    private static final double STEP_HEIGHT = 0.12;
    private static final double SNAP_DISTANCE = 1.2;

    private final Vec3[] foot = new Vec3[6];
    private final Vec3[] prevFoot = new Vec3[6];
    private final Vec3[] from = new Vec3[6];
    private final Vec3[] to = new Vec3[6];
    private final int[] stepTick = {-1, -1, -1, -1, -1, -1};

    /** Where a foot rests in model space (pixels), with the body standing on flat ground. */
    public static Vec3 restModel(int leg) {
        double[] l = LEGS[leg];
        return new Vec3(l[0] + l[2] * REST_REACH, 24, l[1] + l[3]);
    }

    /** Model space (pixels) to an offset in the world, for an ant at the origin with this up and forward. */
    public static Vec3 modelToWorld(Vec3 model, Vec3 up, Vec3 forward) {
        Vec3 left = up.cross(forward).normalize();
        double lx = model.x / 16;
        double ly = 1.501 - model.y / 16;
        double lz = -model.z / 16;
        return left.scale(lx).add(up.scale(ly)).add(forward.scale(lz));
    }

    /** An offset in the world to model space (pixels), the inverse of {@link #modelToWorld}. */
    public static Vec3 worldToModel(Vec3 offset, Vec3 up, Vec3 forward) {
        Vec3 left = up.cross(forward).normalize();
        return new Vec3(offset.dot(left) * 16, (1.501 - offset.dot(up)) * 16, -offset.dot(forward) * 16);
    }

    /**
     * {@code lookYaw} is how far the body is turned by looking around (radians, + = left): the feet rest under the
     * turned body, so turning makes the legs step after it.
     */
    public void tick(CourierAnt ant, Vec3 pos, Vec3 up, Vec3 forward, Vec3 velocity, double lookYaw) {
        Vec3 left0 = up.cross(forward).normalize();
        forward = forward.scale(Math.cos(lookYaw)).add(left0.scale(Math.sin(lookYaw))).normalize();
        boolean[] groupStepping = new boolean[2];
        for (int i = 0; i < 6; i++) {
            if (stepTick[i] >= 0) {
                groupStepping[GROUP[i]] = true;
            }
        }
        for (int i = 0; i < 6; i++) {
            Vec3 target = ground(ant, pos.add(modelToWorld(restModel(i), up, forward)), up);
            if (foot[i] == null) {
                foot[i] = prevFoot[i] = target;
                continue;
            }
            prevFoot[i] = foot[i];
            if (stepTick[i] >= 0) {
                stepTick[i]++;
                double t = Math.min(1, stepTick[i] / (double) STEP_TICKS);
                foot[i] = from[i].lerp(to[i], t).add(up.scale(Math.sin(Math.PI * t) * STEP_HEIGHT));
                if (t >= 1) {
                    stepTick[i] = -1;
                }
                continue;
            }
            double away = foot[i].distanceTo(target);
            if (away > SNAP_DISTANCE) {
                foot[i] = prevFoot[i] = target;
            } else if (away > STEP_DISTANCE && !groupStepping[1 - GROUP[i]]) {
                groupStepping[GROUP[i]] = true;
                stepTick[i] = 0;
                from[i] = foot[i];
                // Lead the step a little so the foot lands ahead of a moving body.
                to[i] = target.add(velocity.scale(STEP_TICKS));
            }
        }
    }

    /** The surface under a rest point, looking along the ant's down. */
    private static Vec3 ground(CourierAnt ant, Vec3 rest, Vec3 up) {
        Vec3 start = rest.add(up.scale(0.35));
        Vec3 end = rest.subtract(up.scale(0.5));
        BlockHitResult hit = ant.level().clip(new ClipContext(start, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, ant));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getLocation() : rest;
    }

    /** The foot position in the world for this frame, or null before the first tick. */
    public Vec3 foot(int leg, float partial) {
        if (foot[leg] == null) {
            return null;
        }
        return prevFoot[leg].lerp(foot[leg], partial);
    }
}
