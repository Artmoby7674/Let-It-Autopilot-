package dev.letitwalkautopilot.foot;

import dev.letitwalk.content.LegFootBlock;
import dev.letitwalk.content.LegJointBlockEntity;
import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.core.JointChain;
import dev.letitwalk.walker.BuiltLeg;
import dev.letitwalk.walker.ConstraintGuard;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalk.walker.WalkerCargo;
import dev.letitwalk.walker.WalkerFrame;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.mixin.WalkerSnapAccessor;
import dev.letitwalkautopilot.util.PlotScan;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.physics.constraint.FreeConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.physics.constraint.RotaryConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.RotaryConstraintHandle;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.mixinterface.clip_overwrite.ClipContextExtension;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * How one leg's foot moves. The last joint above the palm is an ankle: it turns whichever way keeps the palm flat, or
 * along the slope it stands on, while the joints above it carry the ankle to its place. Toes hang down when the foot
 * is up and bend to the ground under each toe tip as it comes down.
 *
 * <p>"Rest" coordinates are Let it Walk's: blocks from the Walker Core's corner, in the pose the walker was built in.
 */
public final class FootRig {
    private static final Map<BuiltLeg, FootRig> RIGS = new WeakHashMap<>();
    /** Furthest a toe bends up, and down while the foot stands. */
    private static final double TOE_UP = Math.toRadians(50);
    private static final double TOE_DOWN = Math.toRadians(60);
    /** Radians per second a toe turns at most. */
    private static final double TOE_SPEED = 8.0;
    /** Radians a palm turns per physics step at most. */
    private static final double PALM_STEP = 0.15;
    /** Steepest slope a palm lies along. */
    private static final double PALM_TILT = Math.tan(Math.toRadians(25));

    final BuiltLeg built;
    /** Joints, which is also the number of the leg's own parts: the palm is the last of them, toes come after. */
    final int joints;
    /** The leg without its foot, ending at the ankle; null when this foot has no ankle. */
    @Nullable
    private final JointChain toAnkle;
    /** Ankle to foot point, in rest coordinates. */
    private final Vector3d ankleToFoot = new Vector3d();
    /** The palm's turn in the walker body's own frame. */
    private final Quaterniond palm = new Quaterniond();
    private boolean started;
    private boolean active;

    private Toe[] toes = new Toe[0];
    private boolean toesReady;
    private long lastTick = Long.MIN_VALUE;
    private Vector3d slope = new Vector3d(0, 1, 0);
    /** Half the size of the palm's sole along x and z, and its middle, in rest coordinates; null until read. */
    @Nullable
    private double[] sole;
    /** The underside of the palm and each toe: part, then plot position. Null until read. */
    @Nullable
    List<Pad> pads;
    /** Ticks until a foot that came down leaves its print (its toes settle first), or -1. */
    int print = -1;

    record Pad(int part, Vec3 plot) {
    }

    private static final class Toe {
        int part;
        int parent;
        int depth;
        Vector3d pivot;
        Vector3d axis;
        Vector3d tip;
        double droop;
        double angle;
        double goal;
        final Vector3d position = new Vector3d();
        final Quaterniond turn = new Quaterniond();
        boolean posed;
    }

    private FootRig(BuiltLeg built) {
        this.built = built;
        this.joints = built.joints.size();
        JointChain chain = null;
        if (FootPlan.on() && joints >= 3 && built.segments.size() >= joints) {
            int bends = 0;
            for (int i = 0; i < joints - 1; i++) {
                if (!built.joints.get(i).swivel) {
                    bends++;
                }
            }
            double[] ankle = built.restPivots[joints - 1];
            ankleToFoot.set(built.restFoot[0] - ankle[0], built.restFoot[1] - ankle[1], built.restFoot[2] - ankle[2]);
            // A long last part is a shin, not a palm: held upright it would leave the leg without a knee.
            boolean flat = built.segments.size() > joints
                    || ankleToFoot.length() <= Math.max(1.6, 0.3 * built.chain.reach());
            if (bends >= 2 && flat) {
                boolean[] swivel = new boolean[joints - 1];
                for (int i = 0; i < swivel.length; i++) {
                    swivel[i] = built.joints.get(i).swivel;
                }
                chain = JointChain.forLeg(Arrays.copyOf(built.restPivots, joints - 1),
                        Arrays.copyOf(built.restAxes, joints - 1), ankle.clone(), swivel,
                        Arrays.copyOf(built.restOffsets, joints - 1));
            }
        }
        this.toAnkle = chain;
    }

    public static FootRig of(BuiltLeg built) {
        return RIGS.computeIfAbsent(built, FootRig::new);
    }

    public boolean hasAnkle() {
        return toAnkle != null;
    }

    public int toeCount() {
        return built.segments.size() - joints;
    }

    // ---- Palm --------------------------------------------------------------------------------------------------

    /** Before Let it Walk turns a walker's joints, every physics step. */
    public static void beforeSolve(WalkerCoreBlockEntity be, ServerSubLevel body, long time) {
        Set<UUID> own = null;
        for (LegRuntime leg : be.legs) {
            FootRig rig = of(leg.built);
            rig.active = false;
            if (leg.arm) {
                continue;
            }
            if (rig.lastTick != time) {
                rig.lastTick = time;
                if (own == null) {
                    own = own(be, body);
                }
                rig.sense(be, body, leg, own, time);
            }
            if (rig.toAnkle != null) {
                rig.turnPalm(body, leg);
            }
        }
    }

    private static Set<UUID> own(WalkerCoreBlockEntity be, ServerSubLevel body) {
        Set<UUID> own = new HashSet<>(be.carried.keySet());
        own.add(body.getUniqueId());
        for (LegRuntime leg : be.legs) {
            own.addAll(leg.built.segments);
        }
        return own;
    }

    private Quaterniond chainTurn(int count) {
        Quaterniond q = new Quaterniond();
        for (int k = 0; k < count; k++) {
            double[] a = built.restAxes[k];
            q.mul(new Quaterniond().fromAxisAngleRad(a[0], a[1], a[2], built.angles[k]));
        }
        return q;
    }

    private void turnPalm(ServerSubLevel body, LegRuntime leg) {
        Quaterniond along = chainTurn(joints);
        if (!started || !palm.isFinite()) {
            started = true;
            palm.set(along);
        }
        Vector3d up = new Vector3d(0, 1, 0);
        if (leg.state != LegRuntime.State.STANCE || leg.grounded) {   // on or over the ground: level with the world
            body.logicalPose().orientation().transformInverse(up.set(slope));
        }
        Vector3d now = along.transform(new Vector3d(0, 1, 0));
        Quaterniond goal = new Quaterniond().rotationTo(now, up).mul(along);
        double cos = Math.min(1, Math.abs(palm.dot(goal)));
        double angle = 2 * Math.acos(cos);
        palm.slerp(goal, angle <= PALM_STEP ? 1 : PALM_STEP / angle).normalize();
    }

    /** Stands in for Let it Walk's leg solver: brings the ankle to where the flat palm needs it. */
    public double solve(double[] foot, double[] angles, int iterations, double tolerance) {
        double[] upper = Arrays.copyOf(angles, joints - 1);
        double err = toAnkle.solveRobust(ankleFor(foot), upper, iterations, tolerance);
        System.arraycopy(upper, 0, angles, 0, upper.length);
        // The ankle's own pin takes as much of the palm's turn as it can, so the angles stay true to the pose.
        Quaterniond rel = chainTurn(joints - 1).conjugate().mul(palm);
        double[] a = built.restAxes[joints - 1];
        double t = 2 * Math.atan2(rel.x * a[0] + rel.y * a[1] + rel.z * a[2], rel.w);
        angles[joints - 1] = Math.IEEEremainder(t, 2 * Math.PI);
        active = true;
        return err;
    }

    public boolean reachable(double[] foot, double[] angles, double tolerance, int[] budget) {
        return toAnkle.reachable(ankleFor(foot), Arrays.copyOf(angles, joints - 1), tolerance, budget);
    }

    private double[] ankleFor(double[] foot) {
        Vector3d c = palm.transform(new Vector3d(ankleToFoot));
        return new double[]{foot[0] - c.x, foot[1] - c.y, foot[2] - c.z};
    }

    /** The palm's turn to use instead of the chain's for the leg's last part, or null. */
    @Nullable
    public Quaterniondc palmTurn(int part) {
        if (toAnkle == null || part != joints - 1) {
            return null;
        }
        if (!active) {
            started = false;   // moved by hand or gripping: follow the joints, and start over from there
            return null;
        }
        return palm;
    }

    /** A parked walker's joints are left as they are, palm included. */
    public static void hold(WalkerCoreBlockEntity be) {
        for (LegRuntime leg : be.legs) {
            FootRig rig = of(leg.built);
            rig.active = rig.started && leg.manualFoot == null && leg.grip == null && !leg.arm;
        }
    }

    // ---- Ground ------------------------------------------------------------------------------------------------

    /** Once a tick: the slope under the palm, the ground under each toe, and footprints. */
    private void sense(WalkerCoreBlockEntity be, ServerSubLevel body, LegRuntime leg, Set<UUID> own, long time) {
        if (!(be.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Vec3 up = WalkerFrame.turnBack(be.toSurface, new Vec3(0, 1, 0));
        double scale = WalkerFrame.scaleOf(body.logicalPose());
        boolean stands = leg.state == LegRuntime.State.STANCE && leg.grounded;
        if (!stands) {
            slope.set(up.x, up.y, up.z);
        } else if (toAnkle != null && time % 4 == 0) {
            senseSlope(level, up, scale, own);
        }
        if (toeCount() > 0) {
            if (!toesReady && time % 10 == Math.floorMod(built.hashCode(), 10) || !toesReady && toes.length == 0) {
                readToes(level);
            }
            for (Toe toe : toes) {
                toe.goal = goal(level, toe, up, scale, stands, own);
            }
        }
        if (print >= 0 && (print-- == 0 || !stands)) {
            print = -1;
            WalkerTerrain.footprint(be, level, body, this, up);
        }
    }

    private void senseSlope(ServerLevel level, Vec3 up, double scale, Set<UUID> own) {
        Vector3d fitted = new Vector3d(up.x, up.y, up.z);
        int p = joints - 1;
        double[] s = sole(level);
        if (s != null && built.prevDesired != null && built.prevDesired.length > p && built.prevDesired[p] != null
                && Math.max(s[2], s[3]) > 0.6) {
            Quaterniondc turn = built.prevDesiredRot[p];
            Vector3d sideX = level(turn.transform(new Vector3d(1, 0, 0)), up);
            Vector3d sideZ = level(turn.transform(new Vector3d(0, 0, 1)), up);
            Vec3 middle = palmPoint(level, s[0], s[4], s[1], scale);
            if (middle != null && sideX != null && sideZ != null) {
                double x = rise(level, middle, sideX, s[2] * scale, up, own);
                double z = rise(level, middle, sideZ, s[3] * scale, up, own);
                fitted.sub(sideX.mul(x)).sub(sideZ.mul(z)).normalize();
            }
        }
        slope.set(fitted);
    }

    @Nullable
    private static Vector3d level(Vector3d v, Vec3 up) {
        v.sub(new Vector3d(up.x, up.y, up.z).mul(v.dot(up.x, up.y, up.z)));
        return v.lengthSquared() < 0.01 ? null : v.normalize();
    }

    /** How steeply the ground climbs along a side of the palm; 0 where an edge has no ground or a wall. */
    private static double rise(ServerLevel level, Vec3 middle, Vector3d side, double half, Vec3 up, Set<UUID> own) {
        if (half < 0.6) {
            return 0;
        }
        Vec3 out = new Vec3(side.x, side.y, side.z).scale(half - 0.2);
        double reach = Math.max(1.1, half * 0.7);
        Double a = ground(level, middle.add(out), up, reach, reach, own);
        Double b = ground(level, middle.subtract(out), up, reach, reach, own);
        if (a == null || b == null) {
            return 0;
        }
        return Math.max(-PALM_TILT, Math.min(PALM_TILT, (a - b) / (2 * (half - 0.2))));
    }

    /** Height of the ground over {@code at} along up, or null; {@code above} itself when the ray starts in a block. */
    @Nullable
    private static Double ground(ServerLevel level, Vec3 at, Vec3 up, double above, double below, Set<UUID> own) {
        Vec3 from = at.add(up.scale(above));
        ClipContext ctx = new ClipContext(from, at.subtract(up.scale(below)), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, CollisionContext.empty());
        if ((Object) ctx instanceof ClipContextExtension ext) {
            ext.sable$setSubLevelIgnoring(s -> own.contains(s.getUniqueId()));
        }
        BlockHitResult hit = level.clip(ctx);
        if (hit.getType() != HitResult.Type.BLOCK) {
            return null;
        }
        Vec3 point = hit.getLocation();
        SubLevel on = dev.ryanhcode.sable.Sable.HELPER.getContaining(level, hit.getBlockPos());
        if (on != null) {
            if (own.contains(on.getUniqueId())) {
                return null;
            }
            point = on.logicalPose().transformPosition(point);
        }
        return point.subtract(at).dot(up);
    }

    // ---- Toes --------------------------------------------------------------------------------------------------

    @Nullable
    private ServerSubLevel part(ServerLevel level, int k) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        return container != null && k >= 0 && k < built.segments.size()
                && container.getSubLevel(built.segments.get(k)) instanceof ServerSubLevel s && !s.isRemoved() ? s : null;
    }

    /** Finds each toe's hinge: the leg hinge on the palm, or on another toe, that turns the toe's body. */
    private void readToes(ServerLevel level) {
        List<Toe> found = new ArrayList<>();
        int count = built.segments.size();
        boolean all = built.segmentOffsets.length == count;
        boolean[] seen = new boolean[count];
        List<Integer> parents = new ArrayList<>(List.of(joints - 1));
        int[] depth = new int[count];
        for (int at = 0; all && at < parents.size(); at++) {
            int parent = parents.get(at);
            ServerSubLevel sub = part(level, parent);
            if (sub == null) {
                return;
            }
            PlotScan.find(sub, LegJointBlockEntity.class, hinge -> {
                int k = hinge.child() == null ? -1 : built.segments.indexOf(hinge.child());
                if (k < joints || seen[k] || hinge.axis() == null) {
                    return false;
                }
                seen[k] = true;
                depth[k] = depth[parent] + 1;
                Toe toe = new Toe();
                toe.part = k;
                toe.parent = parent;
                toe.depth = depth[k];
                toe.pivot = rest(parent, Vec3.atCenterOf(hinge.getBlockPos()));
                toe.axis = new Vector3d(hinge.axis()).normalize();
                double set = Math.toRadians(Math.abs(hinge.restOffset()));
                double droop = Math.toRadians(AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.TOE_DROOP.get() : 35);
                toe.droop = set > 0 ? set : toe.depth == 1 ? droop : droop * 0.6;
                found.add(toe);
                parents.add(k);
                return false;
            });
        }
        for (Toe toe : found) {
            ServerSubLevel sub = part(level, toe.part);
            if (sub == null) {
                return;
            }
            for (BlockPos p : PlotScan.blocks(sub)) {
                if (level.getBlockState(p).getBlock() instanceof LegFootBlock) {
                    Vector3d at = rest(toe.part, new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5));
                    if (toe.tip == null || at.distanceSquared(toe.pivot) > toe.tip.distanceSquared(toe.pivot)) {
                        toe.tip = at;
                    }
                }
            }
        }
        for (int i = found.size() - 1; i >= 0; i--) {   // a knuckle without a foot block works for the toe past it
            Toe toe = found.get(i);
            for (int j = i + 1; toe.tip == null && j < found.size(); j++) {
                if (found.get(j).parent == toe.part) {
                    toe.tip = found.get(j).tip;   // same rest coordinates
                }
            }
            if (toe.tip == null) {
                toe.tip = new Vector3d(toe.pivot);
            }
        }
        for (Toe toe : found) {
            for (Toe old : toes) {
                if (old.part == toe.part) {
                    toe.angle = old.angle;
                }
            }
        }
        toes = found.toArray(new Toe[0]);
        toesReady = all && toes.length == toeCount();
    }

    private Vector3d rest(int part, Vec3 plot) {
        Vec3 r = plot.add(built.segmentOffsets[part]);
        return new Vector3d(r.x, r.y, r.z);
    }

    /** The angle that puts a toe tip on the ground, or hanging if that is higher or the foot is up. */
    private double goal(ServerLevel level, Toe toe, Vec3 up, double scale, boolean stands, Set<UUID> own) {
        Vector3d arm = new Vector3d(toe.tip).sub(toe.pivot);
        double reach = arm.length();
        if (reach < 0.5 || !toe.posed) {
            return 0;
        }
        Quaterniondc base = parentTurn(toe);
        if (base == null) {
            return 0;
        }
        Vector3d hinge = parentPoint(toe, scale, level);
        if (hinge == null) {
            return 0;
        }
        Vector3d now = toe.turn.transform(new Vector3d(arm)).mul(scale).add(hinge);
        Vec3 tip = new Vec3(now.x, now.y, now.z);
        double above = Math.max(1.0, reach * 0.8) * scale;
        double below = Math.max(1.0, reach * 1.2) * scale;
        Double g = ground(level, tip, up, above, below, own);
        if (g == null) {
            return toe.droop;
        }
        // Tip height over the hinge, along up, is a cos t + b sin t + c.
        Vector3d u = base.transformInverse(new Vector3d(up.x, up.y, up.z));
        double along = arm.dot(toe.axis);
        Vector3d across = new Vector3d(arm).sub(new Vector3d(toe.axis).mul(along));
        double c = u.dot(toe.axis) * along;
        double a = u.dot(across);
        double b = u.dot(new Vector3d(toe.axis).cross(arm));
        double r = Math.hypot(a, b);
        if (r < 1.0e-3) {
            return 0;
        }
        double height = tip.subtract(hinge.x, hinge.y, hinge.z).dot(up) / scale + g / scale + 0.03 - c;
        double mid = Math.atan2(b, a);
        double open = Math.acos(Math.max(-1, Math.min(1, height / r)));
        double one = Math.IEEEremainder(mid + open, 2 * Math.PI);
        double two = Math.IEEEremainder(mid - open, 2 * Math.PI);
        double angle = Math.abs(one) < Math.abs(two) ? one : two;
        if (stands && angle > TOE_DOWN) {
            return toe.droop;   // the ground there is out of reach: hang over the edge
        }
        return Math.max(-TOE_UP, Math.min(stands ? TOE_DOWN : toe.droop, angle));
    }

    @Nullable
    private Quaterniondc parentTurn(Toe toe) {
        if (toe.parent == joints - 1) {
            return built.prevDesiredRot == null || built.prevDesiredRot.length < joints ? null
                    : built.prevDesiredRot[joints - 1];
        }
        for (Toe t : toes) {
            if (t.part == toe.parent) {
                return t.posed ? t.turn : null;
            }
        }
        return null;
    }

    @Nullable
    private Vector3d parentPoint(Toe toe, double scale, ServerLevel level) {
        if (toe.parent == joints - 1) {
            Vec3 p = palmPoint(level, toe.pivot.x, toe.pivot.y, toe.pivot.z, scale);
            return p == null ? null : new Vector3d(p.x, p.y, p.z);
        }
        for (Toe t : toes) {
            if (t.part == toe.parent) {
                ServerSubLevel sub = part(level, t.part);
                return sub == null || !t.posed ? null : place(t.position, t.turn, sub, t.part, toe.pivot, scale);
            }
        }
        return null;
    }

    /** Where a rest point fixed to the palm is in the world now. */
    @Nullable
    private Vec3 palmPoint(ServerLevel level, double x, double y, double z, double scale) {
        int p = joints - 1;
        ServerSubLevel sub = part(level, p);
        if (sub == null || built.prevDesired == null || built.prevDesired.length <= p || built.prevDesired[p] == null) {
            return null;
        }
        Vec3 d = built.prevDesired[p];
        Vector3d at = place(new Vector3d(d.x, d.y, d.z), built.prevDesiredRot[p], sub, p, new Vector3d(x, y, z), scale);
        return new Vec3(at.x, at.y, at.z);
    }

    private Vector3d place(Vector3dc position, Quaterniondc turn, ServerSubLevel sub, int part, Vector3dc rest,
                           double scale) {
        return turn.transform(new Vector3d(rest).sub(origin(sub, part))).mul(scale).add(position);
    }

    /** A body's turning point, in rest coordinates. */
    private Vector3d origin(ServerSubLevel sub, int part) {
        Vector3dc o = sub.logicalPose().rotationPoint();
        Vec3 off = built.segmentOffsets[part];
        return new Vector3d(o.x() + off.x, o.y() + off.y, o.z() + off.z);
    }

    /** After Let it Walk placed a walker's legs, every physics step: place the toes on the palms. */
    public static void placeToes(WalkerCoreBlockEntity be, ServerSubLevel body, double dt,
                                 Map<UUID, WalkerCargo.Pose> posed) {
        if (!(be.getLevel() instanceof ServerLevel level) || dt <= 0) {
            return;
        }
        double scale = WalkerFrame.scaleOf(body.logicalPose());
        for (LegRuntime leg : be.legs) {
            FootRig rig = of(leg.built);
            for (Toe toe : rig.toes) {
                rig.placeToe(be, level, leg, toe, scale, dt, posed);
            }
        }
    }

    private void placeToe(WalkerCoreBlockEntity be, ServerLevel level, LegRuntime leg, Toe toe, double scale, double dt,
                          Map<UUID, WalkerCargo.Pose> posed) {
        Quaterniondc base = parentTurn(toe);
        Vector3d hinge = base == null ? null : parentPoint(toe, scale, level);
        ServerSubLevel sub = part(level, toe.part);
        if (hinge == null || sub == null || !hinge.isFinite() || ConstraintGuard.empty(sub)) {
            toe.posed = false;
            return;
        }
        RigidBodyHandle h = RigidBodyHandle.of(sub);
        if (h == null || !h.isValid()) {
            toe.posed = false;
            return;
        }
        double most = TOE_SPEED * dt;
        toe.angle += Math.max(-most, Math.min(most, toe.goal - toe.angle));
        Quaterniond turn = new Quaterniond(base).mul(new Quaterniond().fromAxisAngleRad(toe.axis.x, toe.axis.y,
                toe.axis.z, toe.angle)).normalize();
        Vector3d position = turn.transform(origin(sub, toe.part).sub(toe.pivot)).mul(scale).add(hinge);
        Vector3d v = new Vector3d();
        Vector3d w = new Vector3d();
        if (toe.posed) {
            v.set(position).sub(toe.position).div(dt);
            Quaterniond d = new Quaterniond(turn).mul(new Quaterniond(toe.turn).conjugate());
            if (d.w < 0) {
                d.set(-d.x, -d.y, -d.z, -d.w);
            }
            double s = Math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
            if (s > 1.0e-9) {
                w.set(d.x, d.y, d.z).mul(2 * Math.atan2(s, d.w) / s / dt);
            }
            limit(v);
            limit(w);
        }
        toe.position.set(position);
        toe.turn.set(turn);
        toe.posed = true;
        h.teleport(new Vector3d(position), new Quaterniond(turn));
        if (leg.grip == null && be.upright()) {
            WalkerSnapAccessor.letitwalkAutopilot$posed(sub, new Vector3d(position), new Quaterniond(turn),
                    new Vector3d(v), new Vector3d(w), dt);
        }
        posed.put(sub.getUniqueId(), new WalkerCargo.Pose(new Vector3d(position), new Quaterniond(turn),
                new Vector3d(sub.logicalPose().rotationPoint()), new Vector3d(v), new Vector3d(w)));
        Vector3d vNow = h.getLinearVelocity(new Vector3d());
        Vector3d wNow = h.getAngularVelocity(new Vector3d());
        h.addLinearAndAngularVelocity(v.sub(vNow), w.sub(wNow));
    }

    /** Let it Walk's own speed limit for leg parts. */
    private static void limit(Vector3d v) {
        if (v.length() > 40) {
            v.normalize(40);
        }
    }

    // ---- Shape of the underside --------------------------------------------------------------------------------

    /** Middle x and z, half sizes along x and z, and height of the palm's sole. */
    private double @Nullable [] sole(ServerLevel level) {
        if (sole == null) {
            ServerSubLevel sub = part(level, joints - 1);
            if (sub == null || built.segmentOffsets.length < joints) {
                return null;
            }
            double x0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, z0 = Double.MAX_VALUE, z1 = -Double.MAX_VALUE;
            double foot = built.restFoot[1];
            for (BlockPos p : PlotScan.blocks(sub)) {
                Vector3d r = rest(joints - 1, Vec3.atLowerCornerOf(p));
                if (r.y < foot + 1.5) {
                    x0 = Math.min(x0, r.x);
                    x1 = Math.max(x1, r.x + 1);
                    z0 = Math.min(z0, r.z);
                    z1 = Math.max(z1, r.z + 1);
                }
            }
            if (x1 < x0) {
                return null;
            }
            sole = new double[]{(x0 + x1) / 2, (z0 + z1) / 2, (x1 - x0) / 2, (z1 - z0) / 2, foot};
        }
        return sole;
    }

    /** The lowest block of every column of the palm and the toes. */
    List<Pad> pads(ServerLevel level) {
        if (pads == null) {
            List<Pad> out = new ArrayList<>();
            for (int k = joints - 1; k < built.segments.size(); k++) {
                ServerSubLevel sub = part(level, k);
                if (sub == null) {
                    return List.of();
                }
                Map<Long, BlockPos> lowest = new java.util.HashMap<>();
                for (BlockPos p : PlotScan.blocks(sub)) {
                    lowest.merge(BlockPos.asLong(p.getX(), 0, p.getZ()), p, (a, b) -> a.getY() <= b.getY() ? a : b);
                }
                for (BlockPos p : lowest.values()) {
                    out.add(new Pad(k, new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5)));
                }
            }
            pads = out;
        }
        return pads;
    }

    @Nullable
    Pose3dc pose(ServerLevel level, int part) {
        ServerSubLevel sub = part(level, part);
        return sub == null ? null : sub.logicalPose();
    }

    // ---- Physics links -----------------------------------------------------------------------------------------

    /** Toes pass through their own walker, like Let it Walk's leg parts do. */
    public static void addFilters(WalkerCoreBlockEntity be, ServerLevel level) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return;
        }
        PhysicsPipeline pipeline = container.physicsSystem().getPipeline();
        for (int i = 0; i < be.legs.size(); i++) {
            BuiltLeg built = be.legs.get(i).built;
            int joints = built.joints.size();
            if (built.segments.size() <= joints || built.segmentOffsets.length != built.segments.size()) {
                continue;
            }
            FootRig rig = of(built);
            if (!rig.filters.isEmpty() && rig.filters.stream().allMatch(PhysicsConstraintHandle::isValid)) {
                continue;
            }
            rig.releaseFilters();
            BuiltLeg.Joint hip = built.joints.get(0);
            ServerSubLevel hull = container.getSubLevel(hip.parent) instanceof ServerSubLevel s ? s : null;
            for (int k = joints; k < built.segments.size(); k++) {
                ServerSubLevel toe = rig.part(level, k);
                // Any point of a body will do as an anchor: these links only switch contacts off.
                rig.filter(pipeline, toe, hull);
                for (int j = 0; j < k; j++) {
                    rig.filter(pipeline, toe, rig.part(level, j));
                }
                for (int o = 0; o < be.legs.size(); o++) {
                    if (o == i) {
                        continue;
                    }
                    BuiltLeg other = be.legs.get(o).built;
                    int from = Math.max(0, other.joints.size() - 2);
                    int to = o < i ? other.segments.size() : Math.min(other.segments.size(), other.joints.size());
                    for (int j = from; j < to; j++) {   // toe to toe once per pair of legs
                        rig.filter(pipeline, toe, of(other).part(level, j));
                    }
                }
            }
        }
    }

    private final List<PhysicsConstraintHandle> filters = new ArrayList<>();

    private void filter(PhysicsPipeline pipeline, @Nullable ServerSubLevel a, @Nullable ServerSubLevel b) {
        if (a == null || b == null || a == b || ConstraintGuard.empty(a) || ConstraintGuard.empty(b)) {
            return;
        }
        PhysicsConstraintHandle h = pipeline.addConstraint(a, b, new FreeConstraintConfiguration(
                new Vector3d(a.logicalPose().rotationPoint()), new Vector3d(b.logicalPose().rotationPoint()),
                new Quaterniond()));
        if (h != null) {
            h.setContactsEnabled(false);
            filters.add(h);
        }
    }

    public void releaseFilters() {
        for (PhysicsConstraintHandle h : filters) {
            if (h.isValid()) {
                h.remove();
            }
        }
        filters.clear();
    }

    public static void release(BuiltLeg built) {
        FootRig rig = RIGS.get(built);
        if (rig != null) {
            rig.releaseFilters();
        }
    }

    /** Hangs the toes of a walker that lost its core on loose hinges, like Let it Walk does with the rest of the leg. */
    public static void limpToes(ServerSubLevelContainer container, BuiltLeg built, List<PhysicsConstraintHandle> out) {
        ServerLevel level = container.getSubLevel(built.joints.get(0).parent) instanceof ServerSubLevel s
                ? s.getLevel() : null;
        if (level == null || built.segments.size() <= built.joints.size()) {
            return;
        }
        FootRig rig = new FootRig(built);
        rig.readToes(level);
        PhysicsPipeline pipeline = container.physicsSystem().getPipeline();
        for (Toe toe : rig.toes) {
            ServerSubLevel parent = rig.part(level, toe.parent);
            ServerSubLevel child = rig.part(level, toe.part);
            if (parent == null || child == null || ConstraintGuard.empty(parent) || ConstraintGuard.empty(child)) {
                continue;
            }
            Vec3 a = built.segmentOffsets[toe.parent];
            Vec3 b = built.segmentOffsets[toe.part];
            RotaryConstraintHandle hinge = (RotaryConstraintHandle) pipeline.addConstraint(parent, child,
                    new RotaryConstraintConfiguration(new Vector3d(toe.pivot).sub(a.x, a.y, a.z),
                            new Vector3d(toe.pivot).sub(b.x, b.y, b.z), new Vector3d(toe.axis), new Vector3d(toe.axis)));
            if (hinge != null) {
                hinge.setContactsEnabled(false);
                hinge.setMotor(RotaryConstraintHandle.DEFAULT_AXIS, 0, 0, 1.5, false, 0);
                out.add(hinge);
            }
        }
    }

    /** Test and debug view: every toe's angle in degrees. */
    public double[] toeAngles() {
        return Arrays.stream(toes).mapToDouble(t -> Math.toDegrees(t.angle)).toArray();
    }
}
