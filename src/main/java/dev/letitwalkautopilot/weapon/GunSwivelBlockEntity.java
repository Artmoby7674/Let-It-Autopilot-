package dev.letitwalkautopilot.weapon;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.constraint.RotaryConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.RotaryConstraintHandle;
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
    @Nullable
    private RotaryConstraintHandle joint;
    private int onStructureTicks;
    private int retryCooldown;
    private int lostTicks;

    private SwivelLimit firstLimit;
    private SwivelLimit secondLimit;

    public GunSwivelBlockEntity(BlockPos pos, BlockState state) {
        super(Weapons.GUN_SWIVEL_BE.get(), pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        firstLimit = new SwivelLimit(this, true);
        secondLimit = new SwivelLimit(this, false);
        behaviours.add(firstLimit);
        behaviours.add(secondLimit);
    }

    /** The two limits' values in degrees (first: Left / Up, second: Right / Down). */
    int[] limits() {
        return new int[]{firstLimit.getValue(), secondLimit.getValue()};
    }

    void setLimits(int[] limits) {
        firstLimit.setValue(limits[0]);
        secondLimit.setValue(limits[1]);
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

    void serverTick() {
        tick();
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        switch (getBlockState().getValue(GunSwivelBlock.PART)) {
            case WHOLE -> tickWhole(server);
            case BASE -> tickBase(server);
            case HEAD -> {
            }
        }
    }

    private void tickWhole(ServerLevel server) {
        if (Sable.HELPER.getContaining(server, worldPosition) == null) {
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
        this.angle = 0;
        this.joint = null;
        setChanged();
    }

    private void tickBase(ServerLevel server) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(server);
        SubLevel parent = Sable.HELPER.getContaining(server, worldPosition);
        SubLevel part = turret == null || container == null ? null : container.getSubLevel(turret);
        if (container == null || !(parent instanceof ServerSubLevel parentSub)
                || !(part instanceof ServerSubLevel partSub) || partSub.isRemoved()) {
            joint = null;
            if (++lostTicks > LOST_LIMIT) {
                // The turret is gone: become a whole swivel again (it re-splits if something is built on it).
                level.setBlock(worldPosition, getBlockState().setValue(GunSwivelBlock.PART, GunSwivelBlock.Part.WHOLE), 3);
            }
            return;
        }
        lostTicks = 0;
        Direction facing = getBlockState().getValue(GunSwivelBlock.FACING);
        // While the walker is piloted, turn toward where the pilot looks.
        double aimed = TurretAim.aim(server, worldPosition, facing, parentSub, partSub, angle);
        aimed = limit(Double.isNaN(aimed) ? angle : aimed, TurretAim.positiveWay(server, facing, partSub));
        if (Math.abs(aimed - angle) > 1.0e-3) {
            angle = aimed;
            setChanged();
        }
        Vector3d axis = new Vector3d(facing.getStepX(), facing.getStepY(), facing.getStepZ());
        if (joint == null || !joint.isValid()) {
            BlockPos headPos = head == null ? partSub.getPlot().getCenterBlock() : head;
            joint = container.physicsSystem().getPipeline().addConstraint(parentSub, partSub,
                    new RotaryConstraintConfiguration(
                            new Vector3d(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5),
                            new Vector3d(headPos.getX() + 0.5, headPos.getY() + 0.5, headPos.getZ() + 0.5),
                            axis, new Vector3d(axis)));
            if (joint == null) {
                return;
            }
            joint.setContactsEnabled(false);
        }
        // Motor gains scale with the turret's inertia around the axis, so big and small turrets turn alike.
        MassData mass = partSub.getMassTracker();
        double inertia = 10;
        if (mass != null && !mass.isInvalid()) {
            inertia = Math.max(10, mass.getInertiaTensor().transform(new Vector3d(axis)).dot(axis));
        }
        double stiffness = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.TURRET_STIFFNESS.get() : 30;
        double damping = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.TURRET_DAMPING.get() : 10;
        joint.setMotor(RotaryConstraintHandle.DEFAULT_AXIS, angle, stiffness * inertia, damping * inertia, false, 0);
    }

    /** The base was broken or replaced: let the turret part go. */
    void release() {
        if (joint != null && joint.isValid()) {
            joint.remove();
        }
        joint = null;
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
        tag.putDouble("Angle", angle);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        turret = tag.hasUUID("Turret") ? tag.getUUID("Turret") : null;
        head = NbtUtils.readBlockPos(tag, "Head").orElse(null);
        angle = tag.getDouble("Angle");
    }
}
