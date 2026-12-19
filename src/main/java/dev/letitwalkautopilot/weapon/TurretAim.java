package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.util.PlotScan;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Aims gun swivels at the spot the walker's pilot is looking at (the same spot the "> ° <" marker shows).
 *
 * Each swivel turns its turret about its own axis so the gun on the turret (or on a turret further up, for a pitch
 * swivel stacked on a yaw swivel) points at that spot. The gun is found on the turret: a Create Big Cannons cannon
 * (pointing from its breech along the barrel) or a WariumCE gun (pointing where it faces). A turret with no gun
 * found is left where it is.
 */
final class TurretAim {
    private static final double RANGE = 256;
    /** How often the guns on a turret are looked for again (they can be built or broken). */
    private static final long GUN_SCAN = 100;
    private static final String CBC = "createbigcannons";

    /** A gun on a turret part: its centre, the way it fires and its muzzle end, in the part's own (plot) space. */
    private record Gun(Vec3 at, Vec3 dir, Vec3 muzzle) {
    }

    private record Scan(long time, @Nullable Gun gun) {
    }

    private static final Map<UUID, Scan> GUNS = new HashMap<>();

    private TurretAim() {
    }

    /**
     * The new aim angle for a swivel (its BASE at {@code base} on {@code parent}, turning {@code part}), or NaN to
     * leave it as it is (no pilot, or no gun on the turret).
     */
    static double aim(ServerLevel level, BlockPos base, Direction facing, SubLevel parent, SubLevel part,
                      double commanded) {
        // The autopilot's target if it is shooting at something, otherwise where the pilot looks.
        Vec3 auto = WalkerGuns.target(level, WariumCompat.root(level, parent));
        ServerPlayer pilot = auto == null ? pilot(level, parent) : null;
        if (auto == null && pilot == null) {
            return Double.NaN;
        }
        Gun gun = null;
        SubLevel gunPart = null;
        for (SubLevel p : WariumCompat.parts(level, part)) {
            gun = gun(level, p);
            if (gun != null) {
                gunPart = p;
                break;
            }
        }
        if (gun == null) {
            return Double.NaN;
        }
        Vec3 target = auto != null ? auto : lookSpot(level, pilot);

        Pose3dc parentPose = parent.logicalPose();
        Pose3dc gunPose = gunPart.logicalPose();
        Vector3d axisLocal = new Vector3d(facing.getStepX(), facing.getStepY(), facing.getStepZ());
        Vector3d axis = parentPose.transformNormal(new Vector3d(axisLocal)).normalize();
        Vec3 pivot = parentPose.transformPosition(Vec3.atCenterOf(base));
        Vec3 dirW = gunPose.transformNormal(gun.dir());

        Vector3d d = flatten(new Vector3d(dirW.x, dirW.y, dirW.z), axis);
        Vector3d v = flatten(new Vector3d(target.x - pivot.x, target.y - pivot.y, target.z - pivot.z), axis);
        if (d.lengthSquared() < 1.0e-6 || v.lengthSquared() < 1.0e-6) {
            return Double.NaN;
        }
        d.normalize();
        v.normalize();
        double delta = Math.atan2(axis.dot(new Vector3d(d).cross(v)), d.dot(v));

        // Where the turret actually is: its turn relative to the part it sits on, about the swivel's axis.
        Quaterniond rel = new Quaterniond(parentPose.orientation()).conjugate().mul(part.logicalPose().orientation());
        double actual = 2 * Math.atan2(rel.x * axisLocal.x + rel.y * axisLocal.y + rel.z * axisLocal.z, rel.w);
        // Kept continuous with the last command, so the turret never spins the long way round.
        double unwrapped = commanded + wrap(actual - commanded);
        return unwrapped + delta;
    }

    /**
     * Where a walker's guns point, for its pilot's reticle: the gun on the highest turret (or on the body), as a ray
     * from just past its muzzle along its barrel, in that part's own space. With no gun, the walker's forward
     * direction (the client draws that from the pilot's eyes). Null if the walker is not on a structure.
     */
    @Nullable
    static dev.letitwalkautopilot.network.AutopilotNetwork.GunSightPayload sight(ServerLevel level,
                                                                                    WalkerCoreBlockEntity core) {
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (body == null) {
            return null;
        }
        SubLevel root = WariumCompat.root(level, body);
        List<SubLevel> parts = WariumCompat.parts(level, root);
        for (int i = parts.size() - 1; i >= 0; i--) {
            Gun gun = gun(level, parts.get(i));
            if (gun != null) {
                Vec3 start = gun.muzzle().add(gun.dir().scale(0.75));
                return new dev.letitwalkautopilot.network.AutopilotNetwork.GunSightPayload(parts.get(i).getUniqueId(),
                        true, start, gun.dir());
            }
        }
        Direction forward = core.getBlockState().getValue(dev.letitwalk.content.WalkerCoreBlock.FACING);
        return new dev.letitwalkautopilot.network.AutopilotNetwork.GunSightPayload(body.getUniqueId(), false,
                Vec3.ZERO, Vec3.atLowerCornerOf(forward.getNormal()));
    }

    /** The player piloting the walker this structure belongs to, or null. */
    @Nullable
    private static ServerPlayer pilot(ServerLevel level, SubLevel parent) {
        SubLevel root = WariumCompat.root(level, parent);
        WalkerCoreBlockEntity core = PlotScan.find(root, WalkerCoreBlockEntity.class, WalkerCoreBlockEntity::isAssembled);
        return core == null ? null : WalkerPilots.pilot(level, core);
    }

    /** What the pilot is looking at, up to {@link #RANGE} blocks away. */
    private static Vec3 lookSpot(ServerLevel level, ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        // Seated on a structure, the player sits in its plot: bring the eyes out to where they are in the world.
        SubLevel seat = Sable.HELPER.getContaining(level, eye);
        if (seat != null) {
            eye = seat.logicalPose().transformPosition(eye);
        }
        Vec3 end = eye.add(player.getViewVector(1f).scale(RANGE));
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                player));
        return hit.getType() == HitResult.Type.MISS ? end : hit.getLocation();
    }

    private static Vector3d flatten(Vector3d v, Vector3d axis) {
        return v.sub(new Vector3d(axis).mul(v.dot(axis)));
    }

    private static double wrap(double a) {
        a = (a + Math.PI) % (2 * Math.PI);
        if (a < 0) {
            a += 2 * Math.PI;
        }
        return a - Math.PI;
    }

    /** The gun on a turret part, looked for again every few seconds. */
    @Nullable
    private static Gun gun(ServerLevel level, SubLevel part) {
        long now = level.getGameTime();
        Scan scan = GUNS.get(part.getUniqueId());
        if (scan != null && now - scan.time() < GUN_SCAN) {
            return scan.gun();
        }
        Gun gun = findGun(level, part);
        GUNS.put(part.getUniqueId(), new Scan(now, gun));
        return gun;
    }

    @Nullable
    private static Gun findGun(ServerLevel level, SubLevel part) {
        BoundingBox3ic box = part.getPlot().getBoundingBox();
        List<BlockPos> cannon = new ArrayList<>();
        BlockPos breech = null;
        Gun warium = null;
        for (BlockPos p : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
            BlockState state = level.getBlockState(p);
            if (state.isAir()) {
                continue;
            }
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (CBC.equals(id.getNamespace()) && cannonPart(id.getPath())) {
                cannon.add(p.immutable());
                if (breech == null && id.getPath().contains("breech")) {
                    breech = p.immutable();
                }
            } else if (warium == null && (state.is(WariumCompat.LIGHT) || state.is(WariumCompat.HEAVY)
                    || state.is(WariumCompat.MISSILE) || state.is(WalkerGuns.SMALL) || state.is(WalkerGuns.MEDIUM)
                    || state.is(WalkerGuns.LARGE))) {
                Direction facing = facing(state);
                if (facing != null) {
                    warium = new Gun(Vec3.atCenterOf(p), Vec3.atLowerCornerOf(facing.getNormal()), Vec3.atCenterOf(p));
                }
            }
        }
        if (breech != null && cannon.size() > 1) {
            // A cannon fires from its breech along its barrel: towards the middle of its other blocks.
            Vec3 mid = Vec3.ZERO;
            int n = 0;
            for (BlockPos p : cannon) {
                if (!p.equals(breech)) {
                    mid = mid.add(Vec3.atCenterOf(p));
                    n++;
                }
            }
            Vec3 from = Vec3.atCenterOf(breech);
            Vec3 dir = mid.scale(1.0 / n).subtract(from);
            if (dir.lengthSqr() > 1.0e-4) {
                Vec3 along = dir.normalize();
                Vec3 muzzle = from;
                for (BlockPos p : cannon) {
                    Vec3 c = Vec3.atCenterOf(p);
                    if (c.subtract(from).dot(along) > muzzle.subtract(from).dot(along)) {
                        muzzle = c;
                    }
                }
                return new Gun(from, along, muzzle);
            }
        }
        return warium;
    }

    /** Blocks of the cannon itself (not mounts, shells or charges sitting on the turret). */
    private static boolean cannonPart(String path) {
        return path.contains("barrel") || path.contains("chamber") || path.contains("breech")
                || path.contains("recoil_spring");
    }

    @Nullable
    private static Direction facing(BlockState state) {
        for (Property<?> property : state.getProperties()) {
            if (property instanceof DirectionProperty dp && property.getName().equals("facing")) {
                return state.getValue(dp);
            }
        }
        return null;
    }
}
