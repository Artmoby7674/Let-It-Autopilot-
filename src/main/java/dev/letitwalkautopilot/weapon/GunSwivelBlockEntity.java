package dev.letitwalkautopilot.weapon;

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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.UUID;

/**
 * The gun swivel's state. While WHOLE and on a structure it asks {@link TurretAssembly} to split it; as the BASE it
 * keeps the turning joint to its turret part (making it again after a reload) and drives the joint's motor to the
 * aim angle.
 */
public class GunSwivelBlockEntity extends BlockEntity {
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

    public GunSwivelBlockEntity(BlockPos pos, BlockState state) {
        super(Weapons.GUN_SWIVEL_BE.get(), pos, state);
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
        if (!Double.isNaN(aimed) && Math.abs(aimed - angle) > 1.0e-3) {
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
    public void setRemoved() {
        release();
        LOADED.remove(this);
        super.setRemoved();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (turret != null) {
            tag.putUUID("Turret", turret);
        }
        if (head != null) {
            tag.put("Head", NbtUtils.writeBlockPos(head));
        }
        tag.putDouble("Angle", angle);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        turret = tag.hasUUID("Turret") ? tag.getUUID("Turret") : null;
        head = NbtUtils.readBlockPos(tag, "Head").orElse(null);
        angle = tag.getDouble("Angle");
    }
}
