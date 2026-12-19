package dev.letitwalkautopilot.ant;

import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Idle looking for the Courier Ant (client side only, purely visual).
 * <p>
 * When the ant stands still for a moment it turns its body (the legs step after it) to look at things: at a nearby
 * player, at random spots around it a little up or down, or it "observes" a spot by looking at it and nodding up,
 * down and up again. While it walks the body faces straight ahead.
 */
public final class AntLook {
    private static final double MAX_YAW = Math.toRadians(40);
    private static final double MIN_PITCH = Math.toRadians(-10);
    private static final double MAX_PITCH = Math.toRadians(16);
    /**
     * Springs that pull the angles toward their target: stiffness and damping per tick. Pitch is softer and slower
     * than yaw, so looking up and down eases in and out instead of snapping.
     */
    private static final double YAW_STIFFNESS = 0.05;
    private static final double YAW_DAMPING = 0.35;
    private static final double PITCH_STIFFNESS = 0.025;
    private static final double PITCH_DAMPING = 0.28;
    private static final int SETTLE_TICKS = 15;
    private static final double PLAYER_RANGE = 8;

    /** One pose to hold: angles in radians, or follow the nearest player. */
    private record Pose(double yaw, double pitch, int ticks, boolean player) {
    }

    private final Deque<Pose> queue = new ArrayDeque<>();
    private Pose current;
    private int left;
    private int stillTicks;
    private double yaw;
    private double pitch;
    private double prevYaw;
    private double prevPitch;
    private double yawSpeed;
    private double pitchSpeed;

    public void tick(CourierAnt ant, boolean moving, Vec3 up, Vec3 forward) {
        prevYaw = yaw;
        prevPitch = pitch;
        double targetYaw = 0;
        double targetPitch = 0;
        if (moving) {
            stillTicks = 0;
            queue.clear();
            current = null;
        } else if (++stillTicks > SETTLE_TICKS) {
            if (current == null || --left <= 0) {
                if (queue.isEmpty()) {
                    plan(ant.getRandom());
                }
                current = queue.poll();
                left = current.ticks;
            }
            targetYaw = current.yaw;
            targetPitch = current.pitch;
            if (current.player) {
                Player player = ant.level().getNearestPlayer(ant, PLAYER_RANGE);
                if (player != null) {
                    Vec3 d = player.getEyePosition().subtract(ant.position().add(up.scale(0.3)));
                    Vec3 left = up.cross(forward).normalize();
                    double lx = d.dot(left);
                    double ly = d.dot(up);
                    double lz = d.dot(forward);
                    targetYaw = Math.atan2(lx, lz);
                    targetPitch = Math.atan2(ly, Math.sqrt(lx * lx + lz * lz));
                } else {
                    targetYaw = 0;
                    targetPitch = 0;
                }
            }
        }
        targetYaw = Math.max(-MAX_YAW, Math.min(MAX_YAW, targetYaw));
        targetPitch = Math.max(MIN_PITCH, Math.min(MAX_PITCH, targetPitch));
        yawSpeed += (targetYaw - yaw) * YAW_STIFFNESS - yawSpeed * YAW_DAMPING;
        yaw += yawSpeed;
        pitchSpeed += (targetPitch - pitch) * PITCH_STIFFNESS - pitchSpeed * PITCH_DAMPING;
        pitch += pitchSpeed;
    }

    /** Picks the next little routine. */
    private void plan(RandomSource random) {
        double r = random.nextDouble();
        if (r < 0.4) {
            // Watch the player for a while.
            queue.add(new Pose(0, 0, 40 + random.nextInt(60), true));
        } else if (r < 0.72) {
            // Glance somewhere around, mostly level, sometimes a little up or down.
            double p = random.nextDouble() < 0.6 ? 0 : randomPitch(random);
            queue.add(new Pose(randomYaw(random), p, 30 + random.nextInt(40), false));
        } else if (r < 0.8) {
            // Observe (rare): look at a spot, then slowly up, down, up, and settle.
            double y = randomYaw(random);
            queue.add(new Pose(y, 0, 20, false));
            queue.add(new Pose(y, Math.toRadians(12), 18, false));
            queue.add(new Pose(y, Math.toRadians(-7), 18, false));
            queue.add(new Pose(y, Math.toRadians(12), 18, false));
            queue.add(new Pose(y, 0, 30 + random.nextInt(20), false));
        } else {
            // Rest, facing ahead.
            queue.add(new Pose(0, 0, 30 + random.nextInt(50), false));
        }
    }

    private static double randomYaw(RandomSource random) {
        return (random.nextDouble() * 2 - 1) * MAX_YAW;
    }

    private static double randomPitch(RandomSource random) {
        return MIN_PITCH + random.nextDouble() * (MAX_PITCH - MIN_PITCH);
    }

    /** Body turn left (+) or right (-), radians. */
    public double yaw(float partial) {
        return prevYaw + (yaw - prevYaw) * partial;
    }

    /** Front up (+) or down (-), radians. */
    public double pitch(float partial) {
        return prevPitch + (pitch - prevPitch) * partial;
    }
}
