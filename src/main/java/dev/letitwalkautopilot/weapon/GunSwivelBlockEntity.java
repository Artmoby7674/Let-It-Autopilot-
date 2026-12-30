package dev.letitwalkautopilot.weapon;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.List;
import java.util.UUID;

/**
 * The gun swivel's state. While WHOLE and on a structure it asks {@link TurretAssembly} to split it; as the BASE it
 * keeps the turning joint to its turret part (making it again after a reload) and drives the joint's motor to the
 * aim angle, kept within its two angle limits (see {@link SwivelLimit}).
 */
public class GunSwivelBlockEntity extends SmartBlockEntity {
    /** Ticks to wait after landing on a structure before splitting, so the structure has finished assembling. */
    private static final int SETTLE = 5;
    /** Ticks the turret part may be missing (still loading) before the base gives up on it. */
    private static final int LOST_LIMIT = 100;

    @Nullable
    private UUID turret;
    @Nullable
    private BlockPos head;
    /** The aim angle around the swivel's axis, in radians; 0 is how it was built. */
    private double angle;
    /**
     * The turning joint: free about the swivel's axis, driven by a motor. Its zero is moved along with the turret (see
     * {@link #zero}) so the motor's target always stays small, however many turns the turret makes.
     */
    @Nullable
    private GenericConstraintHandle joint;
    /** The turret's angle (continuous, as {@link #angle}) at which the joint's own angle is 0. */
    private double zero;
    /** The turret's real angle, counted continuously across turns (NaN until measured). */
    private double actualTurns = Double.NaN;
    /** The last measured angle in -pi..pi, to count turns from. */
    private double lastRaw;
    /** Re-zero the joint once the turret is this far (radians) from its zero. */
    private static final double REZERO = Math.PI / 4;
    /** The motor's target never goes further than this from the joint's zero. */
    private static final double MAX_MOTOR_TARGET = Math.PI / 3;
    /** Hard stops at the angle limits, so recoil or a push cannot swing the turret past them. */
    @Nullable
    private GenericConstraintHandle stop;
    private float stopLo = Float.NaN;
    private float stopHi = Float.NaN;
    /** The angle given to the motor: follows {@link #angle} at most at the turret's turning speed. */
    private double driven = Double.NaN;
    /** A little extra turn that builds up against a steady push (a spring, a lopsided load) to cancel it. */
    private double hold;
    /** Turning speed in radians per tick, from the weight on the swivel (looked at every second). */
    private double speed = Double.NaN;
    private int weighTimer;
    private int onStructureTicks;
    private int retryCooldown;
    private int lostTicks;

    private SwivelLimit firstLimit;
    /** The controller this swivel follows (see {@link SwivelControl}), in its dimension; null when not bound. */
    @Nullable
    private BlockPos controller;
    @Nullable
    private String controllerDim;
    /** The turret's front as built, for aiming a turret that carries no gun; set from the placer's look. */
    @Nullable
    private Direction forward;
    /** Who placed it: with Open Parties and Claims, only they and their party or allies steer it from a controller. */
    @Nullable
    private UUID owner;
    /** Taken apart by hand: stays whole even on a structure until it is right-clicked again. */
    private boolean held;
    /** Standing on the world rather than on a structure: what the joint is made against. */
    private static final dev.ryanhcode.sable.companion.math.Pose3d WORLD = new dev.ryanhcode.sable.companion.math.Pose3d();
    private SwivelLimit secondLimit;
    private GunTypeSetting gunType;

    public GunSwivelBlockEntity(BlockPos pos, BlockState state) {
        super(Weapons.GUN_SWIVEL_BE.get(), pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        firstLimit = new SwivelLimit(this, true);
        secondLimit = new SwivelLimit(this, false);
        behaviours.add(firstLimit);
        behaviours.add(secondLimit);
        gunType = new GunTypeSetting(this);
        behaviours.add(gunType);
    }

    /** What the gun on this swivel's turret is for (see {@link GunType}). */
    public GunType gunType() {
        return gunType == null ? GunType.DEFAULT : gunType.gunType();
    }

    /**
     * The gun type of a gun on the structure {@code part}: set on the swivel that turns {@code part} (the one the gun
     * itself sits on); Default when no loaded swivel turns it.
     */
    static GunType typeOf(java.util.UUID part) {
        java.lang.ref.WeakReference<GunSwivelBlockEntity> known = TURNS.get(part);
        GunSwivelBlockEntity last = known == null ? null : known.get();
        if (last != null && part.equals(last.turret) && !last.isRemoved()) {
            return last.gunType();
        }
        for (GunSwivelBlockEntity s : LOADED) {
            if (part.equals(s.turret) && !s.isRemoved()) {
                if (TURNS.size() > 1024) {
                    TURNS.clear();
                }
                TURNS.put(part, new java.lang.ref.WeakReference<>(s));
                return s.gunType();
            }
        }
        return GunType.DEFAULT;
    }

    /** The swivel last found to turn each turret part. */
    private static final java.util.Map<UUID, java.lang.ref.WeakReference<GunSwivelBlockEntity>> TURNS =
            new java.util.HashMap<>();

    /** The two limits' values in degrees (first: Left / Up, second: Right / Down). */
    int[] limits() {
        return new int[]{firstLimit.getValue(), secondLimit.getValue(), gunType.getValue()};
    }

    void setLimits(int[] limits) {
        firstLimit.setValue(limits[0]);
        secondLimit.setValue(limits[1]);
        if (limits.length > 2) {
            gunType.setValue(limits[2]);
        }
    }

    /**
     * The allowed turn, {lo, hi} in radians about the swivel's axis (right-hand rule), from its limits; infinite where
     * free. {@code sign} as for {@link #limit}.
     */
    float[] range(double sign) {
        double first = firstLimit == null ? Double.POSITIVE_INFINITY : firstLimit.radians();
        double second = secondLimit == null ? Double.POSITIVE_INFINITY : secondLimit.radians();
        return new float[]{(float) -(sign > 0 ? second : first), (float) (sign > 0 ? first : second)};
    }

    /**
     * Keeps an aim angle within the limits: Left / Up bounds the turn one way, Right / Down the other. Of the ways to
     * reach {@code wanted}, the one inside the limits nearest the current angle; if none is, the nearer limit.
     */
    private double limit(double wanted, double sign) {
        double first = firstLimit == null ? Double.POSITIVE_INFINITY : firstLimit.radians();
        double second = secondLimit == null ? Double.POSITIVE_INFINITY : secondLimit.radians();
        if (Double.isInfinite(first) && Double.isInfinite(second)) {
            return wanted;
        }
        double hi = sign > 0 ? first : second;   // how far the positive way may go
        double lo = -(sign > 0 ? second : first);
        double best = Double.NaN;
        for (int k = -2; k <= 2; k++) {
            double c = wanted + k * 2 * Math.PI;
            if (c >= lo && c <= hi && (Double.isNaN(best) || Math.abs(c - angle) < Math.abs(best - angle))) {
                best = c;
            }
        }
        if (!Double.isNaN(best)) {
            return best;
        }
        double toHi = Double.isInfinite(hi) ? Double.POSITIVE_INFINITY : Math.abs(wrap(wanted - hi));
        double toLo = Double.isInfinite(lo) ? Double.POSITIVE_INFINITY : Math.abs(wrap(wanted - lo));
        return toHi <= toLo ? hi : lo;
    }

    private static double wrap(double a) {
        a = (a + Math.PI) % (2 * Math.PI);
        if (a < 0) {
            a += 2 * Math.PI;
        }
        return a - Math.PI;
    }

    public double angle() {
        return angle;
    }

    /** Sets where the turret should turn to (radians around the swivel's axis). */
    public void aim(double radians) {
        this.angle = radians;
    }

    @Nullable
    /** Where the turret's head block is, in the turret's own plot (null until split). */
    public BlockPos head() {
        return head;
    }

    public UUID turret() {
        return turret;
    }

    @Nullable
    BlockPos controller() {
        return controller;
    }

    @Nullable
    String controllerDim() {
        return controllerDim;
    }

    boolean held() {
        return held;
    }

    void setHeld(boolean held) {
        this.held = held;
        setChanged();
    }

    /** Takes the controller binding and front from the block entity this swivel was before it split. */
    void copyBinding(GunSwivelBlockEntity from) {
        this.controller = from.controller;
        this.controllerDim = from.controllerDim;
        this.boundFrom = from.boundFrom;
        this.boundCopy = from.boundCopy;
        this.forward = from.forward;
        this.owner = from.owner;
        setChanged();
    }

    @Nullable
    UUID owner() {
        return owner;
    }

    void setOwner(UUID owner) {
        this.owner = owner;
        setChanged();
    }

    void setForward(Direction forward) {
        this.forward = forward;
        setChanged();
    }

    /** The turret's front: as set when placed, else a side square to the axis (horizontal where it can be). */
    Direction forwardOrDefault() {
        if (forward != null) {
            return forward;
        }
        Direction facing = getBlockState().getValue(GunSwivelBlock.FACING);
        return facing.getAxis() == Direction.Axis.Y ? Direction.NORTH : facing.getClockWise();
    }

    void serverTick() {
        tick();
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        rebind(server);
        switch (getBlockState().getValue(GunSwivelBlock.PART)) {
            case WHOLE -> tickWhole(server);
            case BASE -> tickBase(server);
            case HEAD -> {
            }
        }
    }

    private void tickWhole(ServerLevel server) {
        if (held || Sable.HELPER.getContaining(server, worldPosition) == null) {
            onStructureTicks = 0;
            return;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return;
        }
        if (++onStructureTicks >= SETTLE) {
            onStructureTicks = 0;
            retryCooldown = 100;   // if it can't split now (nothing on top, or it's tied to the body), try later
            TurretAssembly.queue(server, worldPosition);
        }
    }

    /** Called by {@link TurretAssembly} once the turret part exists. */
    void linkTo(ServerSubLevel turretPart, BlockPos headPos) {
        this.turret = turretPart.getUniqueId();
        this.head = headPos;
        this.foldOffset = getBlockPos().subtract(headPos);   // where the turret goes back to, as built
        this.angle = 0;
        this.joint = null;
        removeStop();
        this.driven = Double.NaN;
        this.actualTurns = Double.NaN;
        this.hold = 0;
        setChanged();
    }

    /**
     * The limits just changed: a turret that has made whole turns since it was built counts from its own turn again.
     * The limits are measured from how it was built, so otherwise it would be thought far outside them and pushed
     * against its stop to unwind.
     */
    private void unwind(double sign) {
        if (Double.isNaN(actualTurns)) {
            return;
        }
        float[] range = range(sign);
        if (range[0] == seenLo && range[1] == seenHi) {
            return;
        }
        seenLo = range[0];
        seenHi = range[1];
        double turns = wholeTurns(actualTurns, range[0], range[1]);
        if (turns != 0) {
            actualTurns -= turns;
            angle -= turns;
            zero -= turns;
            driven -= turns;
            setChanged();
        }
    }

    /**
     * The whole turns (in radians) to take off {@code turned} so it is within lo..hi, or as near as it gets; of those,
     * so it is nearest 0.
     */
    static double wholeTurns(double turned, double lo, double hi) {
        double full = 2 * Math.PI;
        double near = Math.rint(turned / full);
        double best = near * full;
        double bestOut = Double.MAX_VALUE;
        for (int k = 0; k <= 4; k++) {
            double turns = (near + (k % 2 == 0 ? k / 2 : -(k + 1) / 2)) * full;
            double at = turned - turns;
            double out = Math.max(0, Math.max(lo - at, at - hi));
            if (out < bestOut - 1.0e-6) {
                bestOut = out;
                best = turns;
            }
        }
        return best;
    }

    private float seenLo = Float.NaN;
    private float seenHi = Float.NaN;

    /** Ticks to look for the controller among the blocks that moved with this swivel. */
    private static final int REBIND_TICKS = 20;
    /** This swivel's own position when its controller's was written down, while it may have moved since. */
    @Nullable
    private BlockPos boundFrom;
    /** This swivel is a copy: without a controller of its own it follows none, rather than the original's. */
    private boolean boundCopy;
    private int rebindTicks;

    /**
     * Putting a vehicle together (or taking it apart, or copying it) moves its blocks: a controller that came along is
     * now as far from this swivel as it was before. One that did not come along is still where it was.
     */
    private void rebind(ServerLevel server) {
        if (boundFrom == null) {
            return;
        }
        if (controller == null) {
            boundFrom = null;
            return;
        }
        BlockPos along = controller.offset(worldPosition.subtract(boundFrom));
        if (server.isLoaded(along) && server.getBlockState(along).is(SwivelControl.CONTROLLERS)) {
            controller = along.immutable();
            controllerDim = server.dimension().location().toString();
        } else if (++rebindTicks < REBIND_TICKS) {
            return;
        } else if (boundCopy) {
            controller = null;
            controllerDim = null;
        }
        boundFrom = null;
        boundCopy = false;
        rebindTicks = 0;
        setChanged();
    }

    private void tickBase(ServerLevel server) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(server);
        SubLevel parent = Sable.HELPER.getContaining(server, worldPosition);
        SubLevel part = turret == null || container == null ? null : container.getSubLevel(turret);
        // On a structure, or (assembled by hand) on the world itself, with no parent part.
        if (container == null || parent != null && !(parent instanceof ServerSubLevel)
                || !(part instanceof ServerSubLevel partSub) || partSub.isRemoved()) {
            joint = null;
            removeStop();
            driven = Double.NaN;
            actualTurns = Double.NaN;
            hold = 0;
            if (++lostTicks > LOST_LIMIT) {
                // The turret is gone: become a whole swivel again (it re-splits if something is built on it).
                level.setBlock(worldPosition, getBlockState().setValue(GunSwivelBlock.PART, GunSwivelBlock.Part.WHOLE), 3);
            }
            return;
        }
        lostTicks = 0;
        ServerSubLevel parentSub = (ServerSubLevel) parent;
        dev.ryanhcode.sable.companion.math.Pose3dc parentPose = parentSub == null ? WORLD : parentSub.logicalPose();
        Direction facing = getBlockState().getValue(GunSwivelBlock.FACING);
        double sign = TurretAim.positiveWay(server, facing, partSub);
        unwind(sign);
        // Bound to a controller in use: turn toward where its user looks. Otherwise, while the walker is piloted,
        // toward where the pilot looks.
        double aimed = SwivelControl.aim(server, this, facing, parentPose, partSub, angle);
        if (Double.isNaN(aimed) && parentSub != null) {
            aimed = TurretAim.aim(server, worldPosition, facing, parentSub, partSub, angle);
        }
        aimed = limit(Double.isNaN(aimed) ? angle : aimed, sign);
        if (Math.abs(aimed - angle) > 1.0e-3) {
            angle = aimed;
            setChanged();
        }
        Vector3d axis = new Vector3d(facing.getStepX(), facing.getStepY(), facing.getStepZ());
        boolean rebuilt = false;
        // Where the turret really is, about the axis (0 = as built), counted across turns.
        Quaterniond rel = new Quaterniond(parentPose.orientation()).conjugate()
                .mul(partSub.logicalPose().orientation());
        double raw = 2 * Math.atan2(rel.x * axis.x + rel.y * axis.y + rel.z * axis.z, rel.w);
        if (Double.isNaN(actualTurns)) {
            actualTurns = angle + wrap(raw - angle);   // just loaded or relinked: the turn nearest the aim
        } else {
            actualTurns += wrap(raw - lastRaw);
        }
        lastRaw = raw;
        if (joint == null || !joint.isValid()) {
            rebuilt = true;
            if (head == null || !isHead(server, head, facing)) {
                // A pasted copy may not know where its head block went: look for it on the turret.
                BlockPos found = findHead(partSub, facing);
                if (found != null) {
                    head = found;
                    setChanged();
                }
            }
        }
        if (rebuilt || Math.abs(actualTurns - zero) > REZERO) {
            if (joint != null && joint.isValid()) {
                joint.remove();
            }
            zero = actualTurns;
            joint = buildJoint(container, parentSub, partSub, axis, zero);
            if (joint == null) {
                return;
            }
        }
        // Motor gains scale with the turret's inertia around the axis, so big and small turrets turn alike.
        MassData mass = partSub.getMassTracker();
        double inertia = 10;
        if (mass != null && !mass.isInvalid()) {
            inertia = Math.max(10, mass.getInertiaTensor().transform(new Vector3d(axis)).dot(axis));
        }
        double stiffness = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.TURRET_STIFFNESS.get() : 200;
        double damping = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.TURRET_DAMPING.get() : 30;
        updateStop(container, parentSub, partSub, axis, sign, rebuilt);

        if (--weighTimer <= 0 || Double.isNaN(speed)) {
            weighTimer = 20;
            speed = turnSpeed(server, partSub);
        }
        if (Double.isNaN(driven)) {
            driven = actualTurns;   // just loaded or rebuilt: start from where it is
        }
        // Heavy turrets turn slowly: the motor's aim moves toward the wanted angle at the turret's speed.
        driven += Math.max(-speed, Math.min(speed, angle - driven));
        double error = driven - actualTurns;
        if (Math.abs(angle - driven) < 1.0e-3 && Math.abs(error) < HOLD_WINDOW) {
            // Settled but pushed off the aim: lean a little further into the push until it sits on the aim.
            hold = Math.max(-MAX_HOLD, Math.min(MAX_HOLD, hold + error * HOLD_GAIN));
        } else {
            hold *= 0.95;   // turning: let the correction fade so it does not overshoot
        }
        // Never push past a limit: the hard stop is there, and leaning on it would only make it shake.
        double target = driven + hold;
        float[] range = range(sign);
        if (!Float.isInfinite(range[0]) && target < range[0]) {
            target = range[0];
        }
        if (!Float.isInfinite(range[1]) && target > range[1]) {
            target = range[1];
        }
        // The motor works in the joint's own angle (0 at its zero), kept small so it never wraps around.
        double local = Math.max(-MAX_MOTOR_TARGET, Math.min(MAX_MOTOR_TARGET, target - zero));
        if (Math.abs(angle - actualTurns) > WAKE_ERROR) {
            // A turret that held still falls asleep in the physics engine, and its motor alone does not wake it.
            container.physicsSystem().getPipeline().wakeUp(partSub);
        }
        joint.setMotor(ConstraintJointAxis.ANGULAR_X, local, stiffness * inertia, damping * inertia, false, 0);
    }

    /**
     * A joint between body and turret at the swivel, free only about its axis, whose own angle is 0 when the turret is
     * turned by {@code zeroAngle} from how it was built.
     */
    @Nullable
    private GenericConstraintHandle buildJoint(ServerSubLevelContainer container, ServerSubLevel parentSub,
                                               ServerSubLevel partSub, Vector3d axis, double zeroAngle) {
        BlockPos headPos = head == null ? partSub.getPlot().getCenterBlock() : head;
        Quaterniond frame = new Quaterniond().rotationTo(1, 0, 0, axis.x, axis.y, axis.z);
        Quaterniond turned = new Quaterniond().rotationAxis(-zeroAngle, axis.x, axis.y, axis.z).mul(frame);
        GenericConstraintHandle handle = container.physicsSystem().getPipeline().addConstraint(parentSub, partSub,
                new GenericConstraintConfiguration(
                        new Vector3d(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5),
                        new Vector3d(headPos.getX() + 0.5, headPos.getY() + 0.5, headPos.getZ() + 0.5),
                        frame, turned,
                        java.util.Set.of(ConstraintJointAxis.LINEAR_X, ConstraintJointAxis.LINEAR_Y,
                                ConstraintJointAxis.LINEAR_Z, ConstraintJointAxis.ANGULAR_Y,
                                ConstraintJointAxis.ANGULAR_Z)));
        if (handle != null) {
            handle.setContactsEnabled(false);
        }
        return handle;
    }

    /** A turret this far off its aim (radians, about 0.3 degrees) is kept awake until it gets there. */
    private static final double WAKE_ERROR = 0.005;

    /** Share of the remaining aim error added to the hold correction each tick (about a second to settle). */
    private static final double HOLD_GAIN = 0.05;
    /** The most the hold correction leans into a push, in radians (about 35 degrees). */
    private static final double MAX_HOLD = 0.6;
    /** Aim errors larger than this (radians) are not a steady push but a hit or a big swing: no correction. */
    private static final double HOLD_WINDOW = 0.35;

    /**
     * Turning speed from the weight on the swivel (its turret and everything on top of it): light turrets at the full
     * speed, heavier ones slower by the square root of how much heavier they are, never below the slowest speed.
     */
    private static double turnSpeed(ServerLevel level, SubLevel part) {
        double mass = 0;
        for (SubLevel p : WariumCompat.parts(level, part)) {
            if (p instanceof ServerSubLevel s) {
                MassData m = s.getMassTracker();
                if (m != null && !m.isInvalid()) {
                    mass += m.getMass();
                }
            }
        }
        boolean cfg = AutopilotConfig.SPEC.isLoaded();
        double fast = cfg ? AutopilotConfig.TURRET_SPEED_LIGHT.get() : 240;
        double slow = Math.min(fast, cfg ? AutopilotConfig.TURRET_SPEED_HEAVY.get() : 30);
        double light = cfg ? AutopilotConfig.TURRET_LIGHT_MASS.get() : 10;
        double degrees = mass <= light ? fast : fast * Math.sqrt(light / mass);
        return Math.toRadians(Math.max(slow, Math.min(fast, degrees))) / 20.0;
    }

    /**
     * Keeps the hard stops in step with the angle limits: a second joint between the body and the turret that only
     * limits the turn about the swivel's axis (same zero as the turning joint: the turret as built). None while free.
     */
    private void updateStop(ServerSubLevelContainer container, ServerSubLevel parentSub, ServerSubLevel partSub,
                            Vector3d axis, double sign, boolean rebuilt) {
        float[] range = range(sign);
        if (Float.isInfinite(range[0]) && Float.isInfinite(range[1])
                || Math.abs(range[0]) > Math.PI || Math.abs(range[1]) > Math.PI) {
            removeStop();   // free, or past half a turn (a physics stop cannot hold that): the motor keeps to it
            return;
        }
        float lo = Float.isInfinite(range[0]) ? (float) -Math.PI : range[0];
        float hi = Float.isInfinite(range[1]) ? (float) Math.PI : range[1];
        if (rebuilt || stop == null || !stop.isValid()) {
            removeStop();
            BlockPos headPos = head == null ? partSub.getPlot().getCenterBlock() : head;
            Quaterniond frame = new Quaterniond().rotationTo(1, 0, 0, axis.x, axis.y, axis.z);
            stop = container.physicsSystem().getPipeline().addConstraint(parentSub, partSub,
                    new GenericConstraintConfiguration(
                            new Vector3d(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5),
                            new Vector3d(headPos.getX() + 0.5, headPos.getY() + 0.5, headPos.getZ() + 0.5),
                            frame, new Quaterniond(frame), java.util.Set.of()));
            if (stop == null) {
                return;
            }
            stop.setContactsEnabled(false);
        }
        if (lo != stopLo || hi != stopHi) {
            stop.setLimit(ConstraintJointAxis.ANGULAR_X, lo, hi);
            stopLo = lo;
            stopHi = hi;
        }
    }

    private void removeStop() {
        if (stop != null && stop.isValid()) {
            stop.remove();
        }
        stop = null;
        stopLo = Float.NaN;
        stopHi = Float.NaN;
    }

    private static boolean isHead(ServerLevel level, BlockPos pos, Direction facing) {
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof GunSwivelBlock && state.getValue(GunSwivelBlock.PART) == GunSwivelBlock.Part.HEAD
                && state.getValue(GunSwivelBlock.FACING) == facing;
    }

    /** The head block of a swivel facing this way on the turret part, or null. */
    @Nullable
    private static BlockPos findHead(SubLevel part, Direction facing) {
        GunSwivelBlockEntity be = dev.letitwalkautopilot.util.PlotScan.find(part, GunSwivelBlockEntity.class,
                b -> b.getBlockState().getValue(GunSwivelBlock.PART) == GunSwivelBlock.Part.HEAD
                        && b.getBlockState().getValue(GunSwivelBlock.FACING) == facing);
        return be == null ? null : be.getBlockPos();
    }

    /** The turret was folded back onto the base: forget it (the angle limits stay). */
    void unlink() {
        release();
        turret = null;
        head = null;
        foldOffset = null;
        angle = 0;
        lostTicks = 0;
        retryCooldown = 100;
        setChanged();
    }

    /** Turret plot to base plot, recorded when the turret was split off (null for older saves). */
    @Nullable
    private BlockPos foldOffset;

    @Nullable
    BlockPos foldOffset() {
        return foldOffset;
    }

    @Nullable
    static BlockPos findHeadOn(SubLevel part, Direction facing) {
        return findHead(part, facing);
    }

    /** The base was broken or replaced: let the turret part go. */
    void release() {
        if (joint != null && joint.isValid()) {
            joint.remove();
        }
        joint = null;
        removeStop();
        driven = Double.NaN;
        actualTurns = Double.NaN;
        hold = 0;
    }

    /** Loaded swivels on the server, so turrets can be traced back to the body they sit on. */
    static final java.util.Set<GunSwivelBlockEntity> LOADED =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide) {
            LOADED.add(this);
        }
    }

    @Override
    public void invalidate() {
        release();
        LOADED.remove(this);
        super.invalidate();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        if (turret != null) {
            tag.putUUID("Turret", turret);
        }
        if (head != null) {
            tag.put("Head", NbtUtils.writeBlockPos(head));
        }
        if (foldOffset != null) {
            tag.put("FoldOffset", NbtUtils.writeBlockPos(foldOffset));
        }
        tag.putDouble("Angle", angle);
        if (controller != null) {
            tag.put(GunSwivelItem.CONTROLLER, NbtUtils.writeBlockPos(controller));
            if (controllerDim != null) {
                tag.putString(GunSwivelItem.CONTROLLER_DIM, controllerDim);
            }
            if (!clientPacket) {
                tag.put(SwivelCopy.BOUND_FROM, NbtUtils.writeBlockPos(boundFrom != null ? boundFrom : worldPosition));
                if (boundCopy) {
                    tag.putBoolean(SwivelCopy.BOUND_COPY, true);
                }
                SubLevel on = level == null ? null : Sable.HELPER.getContaining(level, controller);
                if (on != null) {
                    tag.putUUID(SwivelCopy.CONTROLLER_ON, on.getUniqueId());
                }
            }
        }
        if (forward != null) {
            tag.putString("Forward", forward.getSerializedName());
        }
        if (held) {
            tag.putBoolean("Held", true);
        }
        if (owner != null) {
            tag.putUUID("Owner", owner);
        }
        if (!clientPacket) {
            SwivelCopy.schematic(tag, dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext.Type.SAVE);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        if (!clientPacket) {
            SwivelCopy.schematic(tag, dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext.Type.PLACE);
        }
        turret = tag.hasUUID("Turret") ? tag.getUUID("Turret") : null;
        head = NbtUtils.readBlockPos(tag, "Head").orElse(null);
        foldOffset = NbtUtils.readBlockPos(tag, "FoldOffset").orElse(null);
        angle = tag.getDouble("Angle");
        controller = NbtUtils.readBlockPos(tag, GunSwivelItem.CONTROLLER).orElse(null);
        controllerDim = tag.contains(GunSwivelItem.CONTROLLER_DIM) ? tag.getString(GunSwivelItem.CONTROLLER_DIM) : null;
        boundFrom = clientPacket ? null : NbtUtils.readBlockPos(tag, SwivelCopy.BOUND_FROM).orElse(null);
        if (worldPosition.equals(boundFrom)) {
            boundFrom = null;   // did not move
        }
        boundCopy = boundFrom != null && tag.getBoolean(SwivelCopy.BOUND_COPY);
        rebindTicks = 0;
        forward = tag.contains("Forward") ? Direction.byName(tag.getString("Forward")) : null;
        held = tag.getBoolean("Held");
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
    }
}
