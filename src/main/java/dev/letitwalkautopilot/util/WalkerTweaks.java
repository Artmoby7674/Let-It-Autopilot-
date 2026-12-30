package dev.letitwalkautopilot.util;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalk.walker.WalkerFrame;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Walker behaviour added on top of Let it Walk 0.1.5: diving, hanging legs that swing, and legs that hold still once
 * a parked walker has settled. State is kept here, per walker and per leg, rather than in Let it Walk's classes.
 */
public final class WalkerTweaks {
    /** Let it Walk's "lower the body" key bit in the walker's input. */
    private static final int LOWER_KEY = 32;
    /** Ticks the lower key must be held while swimming before the walker dives. */
    private static final int DIVE_HOLD = 10;
    /** A swimming walker floats with its centre of mass this far under the surface. */
    private static final double FLOAT_DEPTH = 0.35;

    private static final Map<WalkerCoreBlockEntity, Dive> DIVES = new WeakHashMap<>();
    private static final Map<WalkerCoreBlockEntity, Body> BODIES = new WeakHashMap<>();
    private static final Map<LegRuntime, double[]> SWINGS = new WeakHashMap<>();

    private WalkerTweaks() {
    }

    private static final class Dive {
        boolean diving;
        boolean under;
        int held;
    }

    private static final class Body {
        long time = Long.MIN_VALUE;
        Vec3 position;
        Vec3 velocity = Vec3.ZERO;
        Vec3 accel = Vec3.ZERO;
        int parkedStill;
    }

    private static boolean on(ModConfigSpec.BooleanValue value) {
        return !AutopilotConfig.SPEC.isLoaded() || value.get();
    }

    // ---- Diving -------------------------------------------------------------------------------------------------

    /**
     * Runs before Let it Walk's swim step. Returns true to skip swimming this tick, so the walker sinks and walks on
     * the bottom with its normal gait.
     */
    public static boolean diveInstead(WalkerCoreBlockEntity be, List<LegRuntime> legs, Vec3 com) {
        Level level = be.getLevel();
        Dive dive = DIVES.computeIfAbsent(be, k -> new Dive());
        if (level == null || !on(AutopilotConfig.DIVING) || be.flying || !be.upright()) {
            dive.diving = dive.under = false;
            dive.held = 0;
            return false;
        }
        double top = waterTop(level, com);
        if (Double.isNaN(top)) top = waterTop(level, com.subtract(0, 1, 0));
        if (Double.isNaN(top)) top = waterTop(level, com.subtract(0, be.standComHeight + 0.5, 0));
        if (Double.isNaN(top)) {   // out of the water: back to normal
            dive.diving = dive.under = false;
            dive.held = 0;
            return false;
        }

        if (!dive.diving) {
            boolean lower = !be.parked && be.isPowered() && (be.input & LOWER_KEY) != 0;
            if (be.swimming && lower) {
                if (++dive.held >= DIVE_HOLD) {
                    dive.diving = true;
                    dive.under = false;
                    dive.held = 0;
                    stopSwimming(be, legs);
                    Vec3 at = WalkerFrame.toWorld(com);
                    level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_SPLASH, SoundSource.BLOCKS, 0.8F, 0.8F);
                    return true;
                }
            } else {
                dive.held = 0;
            }
            return false;
        }

        // Diving: once well under, getting back up to the surface (a jump) hands the walker back to swimming.
        if (com.y < top - FLOAT_DEPTH - 1.0) {
            dive.under = true;
        } else if (dive.under && com.y >= top - FLOAT_DEPTH - 0.25) {
            dive.diving = dive.under = false;
            return false;
        }
        if (be.swimming) stopSwimming(be, legs);
        return true;
    }

    /** The water surface above a point (walker frame), or NaN when the point is not in water. */
    private static double waterTop(Level level, Vec3 point) {
        Vec3 world = WalkerFrame.toWorld(point);
        BlockPos pos = BlockPos.containing(world);
        if (!level.getFluidState(pos).is(FluidTags.WATER)) return Double.NaN;
        int climbed = 0;
        while (climbed++ < 64 && level.getFluidState(pos.above()).is(FluidTags.WATER)) pos = pos.above();
        FluidState fluid = level.getFluidState(pos);
        double y = pos.getY() + fluid.getHeight(level, pos);
        return WalkerFrame.fromWorld(new Vec3(world.x, y, world.z)).y;
    }

    private static void stopSwimming(WalkerCoreBlockEntity be, List<LegRuntime> legs) {
        be.swimming = false;
        be.swimLift = 0;
        be.swimStroke = 0;
        for (LegRuntime leg : legs) {
            leg.flightFoot = null;
            leg.grounded = false;
            leg.state = LegRuntime.State.STANCE;
        }
    }

    // ---- Body motion, shared by the swing and the parking freeze ----------------------------------------------

    /** Once per tick, before Let it Walk solves the legs: track the body's motion. */
    public static void beforeSolve(WalkerCoreBlockEntity be, Pose3dc pose, long time) {
        Body body = BODIES.computeIfAbsent(be, k -> new Body());
        if (body.time == time) return;
        Vec3 now = new Vec3(pose.position().x(), pose.position().y(), pose.position().z());
        if (body.position != null && time - body.time == 1) {
            Vec3 v = now.subtract(body.position);
            body.accel = v.subtract(body.velocity);
            body.velocity = v;
        } else {
            body.accel = Vec3.ZERO;
            body.velocity = Vec3.ZERO;
        }
        body.position = now;
        body.time = time;
        if (on(AutopilotConfig.HANGING_LIMB_SWING)) swingLegs(be, pose, body.accel);
        else SWINGS.clear();
        updateParked(be, body);
    }

    // ---- Hanging legs swing ------------------------------------------------------------------------------------

    /** Gravity in blocks per tick squared, for the pendulum. */
    private static final double GRAVITY = 9.81 / 400.0;
    private static final double DAMPING = 0.06;

    private static boolean hangsFree(LegRuntime leg) {
        return !leg.arm && !leg.grounded && leg.state == LegRuntime.State.STANCE
                && leg.manualFoot == null && leg.flightFoot == null;
    }

    /**
     * Each free-hanging leg is a damped pendulum, hip to foot: the body's acceleration pushes the foot the other way
     * and gravity pulls it back under the hip. The swing is kept in the walker's own frame.
     */
    private static void swingLegs(WalkerCoreBlockEntity be, Pose3dc pose, Vec3 worldAccel) {
        BlockPos core = be.getBlockPos();
        Vec3 a = pose.transformNormalInverse(worldAccel);
        for (LegRuntime leg : be.legs) {
            double[] s = SWINGS.computeIfAbsent(leg, k -> new double[4]);   // offset x, z; velocity x, z
            if (!hangsFree(leg)) {
                s[0] *= 0.7; s[1] *= 0.7; s[2] = 0; s[3] = 0;
                continue;
            }
            double length = Math.max(0.5, leg.hipLocal(core).distanceTo(leg.restFootLocal(core)));
            double k = GRAVITY / length;
            s[2] += -a.x - k * s[0] - DAMPING * s[2];
            s[3] += -a.z - k * s[1] - DAMPING * s[3];
            s[0] += s[2];
            s[1] += s[3];
            double most = 0.6 * length;
            double r = Math.hypot(s[0], s[1]);
            if (r > most) {
                s[0] *= most / r; s[1] *= most / r;
                s[2] *= 0.5; s[3] *= 0.5;
            }
        }
    }

    /** The swing to add to a hanging foot (walker frame): sideways, and up a little along the pendulum's arc. */
    public static Vec3 swingOffset(LegRuntime leg, BlockPos core) {
        if (!hangsFree(leg)) return Vec3.ZERO;
        double[] s = SWINGS.get(leg);
        if (s == null || (s[0] == 0 && s[1] == 0)) return Vec3.ZERO;
        double length = Math.max(0.5, leg.hipLocal(core).distanceTo(leg.restFootLocal(core)));
        double r2 = s[0] * s[0] + s[1] * s[1];
        double rise = length - Math.sqrt(Math.max(0, length * length - r2));
        return new Vec3(s[0], rise, s[1]);
    }

    // ---- Parked legs hold still --------------------------------------------------------------------------------

    /** Ticks a parked walker must sit lowered and still before its legs freeze. */
    private static final int PARK_SETTLE = 20;

    private static void updateParked(WalkerCoreBlockEntity be, Body body) {
        boolean settled = be.parked
                && on(AutopilotConfig.FREEZE_PARKED_LEGS)
                && be.parkDrop > 0
                && Math.abs(be.parkGoal - be.parkDrop) < 0.01
                && body.velocity.lengthSqr() < 1.0e-4
                && allPlanted(be);
        body.parkedStill = settled ? body.parkedStill + 1 : 0;
    }

    private static boolean allPlanted(WalkerCoreBlockEntity be) {
        boolean any = false;
        for (LegRuntime leg : be.legs) {
            if (leg.manualFoot != null || leg.grip != null) return false;   // an arm at work: the legs' solver moves it
            if (leg.arm) continue;
            if (!leg.grounded || leg.state != LegRuntime.State.STANCE) return false;
            any = true;
        }
        return any;
    }

    /** The walkers that moved their legs lately (server side). */
    public static List<WalkerCoreBlockEntity> walkers() {
        return List.copyOf(BODIES.keySet());
    }

    /** True while a parked walker's legs should not be moved. */
    public static boolean legsFrozen(WalkerCoreBlockEntity be) {
        Body body = BODIES.get(be);
        return body != null && body.parkedStill >= PARK_SETTLE;
    }
}
