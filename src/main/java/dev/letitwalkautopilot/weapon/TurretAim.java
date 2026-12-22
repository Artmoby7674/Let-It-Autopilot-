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

import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.util.SightMath;
import dev.letitwalkautopilot.util.SightRay;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import java.util.HashSet;
import java.util.Set;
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
    private record Gun(Vec3 at, Vec3 dir, Vec3 muzzle, boolean cbc) {
    }

    private record Scan(long time, @Nullable Gun gun) {
    }

    private static final Map<UUID, Scan> GUNS = new HashMap<>();

    private TurretAim() {
    }

    /**
     * The new aim angle for a swivel (its BASE at {@code base} on {@code parent}, turning {@code part}), or NaN to
     * leave it as it is (no pilot, no gun on the turret, or the pilot has not selected a kind this turret carries).
     */
    static double aim(ServerLevel level, BlockPos base, Direction facing, SubLevel parent, SubLevel part,
                      double commanded) {
        // The autopilot's target if it is shooting at something, otherwise where the pilot looks.
        Vec3 auto = WalkerGuns.target(level, WariumCompat.root(level, parent));
        WalkerCoreBlockEntity core = auto == null ? core(level, parent) : null;
        ServerPlayer pilot = core == null ? null : WalkerPilots.pilot(level, core);
        if (auto == null && pilot == null) {
            return Double.NaN;
        }
        if (auto == null) {
            // Following the pilot's look: only turrets carrying the selected kind; with None, every turret holds.
            // In Weapons Control the look never moves the guns: they only turn to the pilot's lock.
            if (PilotLock.weaponsControl(level, core)) {
                return Double.NaN;
            }
            String selected = PilotWeapons.selected(pilot);
            if (selected.isEmpty() || !PilotWeapons.carries(level, part, selected)) {
                return Double.NaN;
            }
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
        Vec3 target = auto != null ? auto : lookSpot(level, pilot, core);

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
     * Which way a positive turn of a swivel goes: +1 when it is to the left (a swivel turning about a vertical axis)
     * or up (about a horizontal axis), -1 when it is right or down. Up is judged from the gun on the turret as built;
     * without one, +1.
     */
    static double positiveWay(ServerLevel level, Direction facing, SubLevel part) {
        if (facing.getAxis() == Direction.Axis.Y) {
            return facing == Direction.UP ? 1 : -1;
        }
        for (SubLevel p : WariumCompat.parts(level, part)) {
            Gun gun = gun(level, p);
            if (gun != null) {
                // Turning +angle about the axis moves the barrel towards axis x barrel: up when that points up.
                Vec3 axis = Vec3.atLowerCornerOf(facing.getNormal());
                double up = axis.cross(gun.dir()).y;
                return up < 0 ? -1 : 1;
            }
        }
        return 1;
    }

    /** How the main sight may move (see SightMath), in the body's own space; recomputed every second. */
    private record Frame(UUID body, int freedom, Vec3 axis, Vec3 forward, List<SightMath.Arc> arcs, long time) {
    }

    private static final Map<UUID, Frame> FRAMES = new HashMap<>();
    private static final long FRAME_TTL = 20;
    private static final int MAX_RAYS = 64;

    @Nullable
    private static Frame frame(ServerLevel level, WalkerCoreBlockEntity core) {
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (body == null) {
            return null;
        }
        long now = level.getGameTime();
        Frame cached = FRAMES.get(body.getUniqueId());
        if (cached != null && now - cached.time() < FRAME_TTL && now >= cached.time()) {
            return cached;
        }
        Pose3dc bodyPose = body.logicalPose();
        Set<UUID> parts = new HashSet<>();
        for (SubLevel p : WariumCompat.parts(level, WariumCompat.root(level, body))) {
            parts.add(p.getUniqueId());
        }
        // Every swivel turning a turret of this walker, its axis brought into the body's space.
        Vec3 first = null;
        boolean several = false;
        List<SightMath.Arc> arcs = new ArrayList<>();
        dev.ryanhcode.sable.api.sublevel.SubLevelContainer container =
                dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level);
        for (GunSwivelBlockEntity swivel : GunSwivelBlockEntity.LOADED) {
            if (swivel.getLevel() != level || swivel.turret() == null || !parts.contains(swivel.turret())) {
                continue;
            }
            SubLevel on = Sable.HELPER.getContaining(level, swivel.getBlockPos());
            if (on == null || !parts.contains(on.getUniqueId())) {
                continue;
            }
            Direction f = swivel.getBlockState().getValue(GunSwivelBlock.FACING);
            Vec3 axis = bodyPose.transformNormalInverse(on.logicalPose().transformNormal(Vec3.atLowerCornerOf(f.getNormal()))).normalize();
            arcs.add(arc(level, container, swivel, f, on, bodyPose, axis));
            if (first == null) {
                first = axis;
            } else if (Math.abs(first.dot(axis)) < 0.95) {
                several = true;
            }
        }
        int freedom = several ? SightMath.FREE : first != null ? SightMath.ONE_AXIS : SightMath.FIXED;
        Direction facing = core.getBlockState().getValue(dev.letitwalk.content.WalkerCoreBlock.FACING);
        Frame frame = new Frame(body.getUniqueId(), freedom, first == null ? Vec3.ZERO : first,
                Vec3.atLowerCornerOf(facing.getNormal()), SightMath.merge(arcs), now);
        FRAMES.put(body.getUniqueId(), frame);
        return frame;
    }

    /**
     * Whether a gun on {@code gunPart} may shoot at {@code target} from {@code from} as far as the swivels turning it
     * allow: false when the target is outside one of their limits (the turret then stops at its limit, and the gun
     * would only reach it with Warium's own aim). Guns not on a turret are always allowed.
     */
    static boolean withinLimits(ServerLevel level, SubLevel body, SubLevel gunPart, Vec3 from, Vec3 target) {
        if (gunPart == body) {
            return true;
        }
        Vec3 dir = target.subtract(from);
        if (dir.lengthSqr() < 1.0e-6) {
            return true;
        }
        dir = dir.normalize();
        Pose3dc bodyPose = body.logicalPose();
        dev.ryanhcode.sable.api.sublevel.SubLevelContainer container =
                dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level);
        if (container == null) {
            return true;
        }
        for (GunSwivelBlockEntity swivel : GunSwivelBlockEntity.LOADED) {
            if (swivel.getLevel() != level || swivel.turret() == null) {
                continue;
            }
            SubLevel turret = container.getSubLevel(swivel.turret());
            if (turret == null || !WariumCompat.parts(level, turret).contains(gunPart)) {
                continue;   // this swivel does not turn the gun's part
            }
            SubLevel on = Sable.HELPER.getContaining(level, swivel.getBlockPos());
            if (on == null) {
                continue;
            }
            Direction f = swivel.getBlockState().getValue(GunSwivelBlock.FACING);
            Vec3 axis = bodyPose.transformNormalInverse(
                    on.logicalPose().transformNormal(Vec3.atLowerCornerOf(f.getNormal()))).normalize();
            SightMath.Arc arc = arc(level, container, swivel, f, on, bodyPose, axis);
            if (arc.free()) {
                continue;
            }
            Vec3 limited = SightMath.limit(dir, List.of(arc), bodyPose::transformNormal);
            if (limited.normalize().dot(dir) < LIMIT_SLACK) {
                return false;
            }
        }
        return true;
    }

    /** Cosine of how far past a swivel's limit a target may be and still be shot at (about 3 degrees). */
    private static final double LIMIT_SLACK = 0.9986;

    /**
     * How far a swivel's guns may turn, in the body's space: about its axis, from the way its gun was built (the gun's
     * direction in its turret, which lines up with the part under the swivel when the turret is at 0).
     */
    private static SightMath.Arc arc(ServerLevel level,
                                     @Nullable dev.ryanhcode.sable.api.sublevel.SubLevelContainer container,
                                     GunSwivelBlockEntity swivel, Direction facing, SubLevel on, Pose3dc bodyPose,
                                     Vec3 axis) {
        SubLevel turret = container == null ? null : container.getSubLevel(swivel.turret());
        Vec3 zero = Vec3.ZERO;
        double sign = 1;
        if (turret != null) {
            sign = positiveWay(level, facing, turret);
            for (SubLevel p : WariumCompat.parts(level, turret)) {
                Gun gun = gun(level, p);
                if (gun != null) {
                    zero = bodyPose.transformNormalInverse(on.logicalPose().transformNormal(gun.dir()));
                    break;
                }
            }
        }
        float[] range = swivel.range(sign);
        if (zero.lengthSqr() < 1.0e-6) {
            range = new float[]{Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY};   // no gun: nothing to hold back
        }
        return new SightMath.Arc(axis, zero, range[0], range[1]);
    }

    /**
     * The pilot's sights: the main sight's freedom, and a ray for every gun on the walker (in its part's space, from
     * just past its muzzle). Null if the walker is not on a structure.
     */
    @Nullable
    static AutopilotNetwork.GunSightPayload sight(ServerLevel level, WalkerCoreBlockEntity core) {
        Frame frame = frame(level, core);
        if (frame == null) {
            return null;
        }
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        List<AutopilotNetwork.GunRay> rays = new ArrayList<>();
        for (SubLevel part : WariumCompat.parts(level, WariumCompat.root(level, body))) {
            Gun cannon = gun(level, part);
            if (cannon != null && cannon.cbc() && rays.size() < MAX_RAYS) {
                rays.add(new AutopilotNetwork.GunRay(part.getUniqueId(), cannon.muzzle().add(cannon.dir().scale(0.75)),
                        cannon.dir(), 0f));
            }
            for (BlockPos pos : wariumGuns(level, part)) {
                if (rays.size() >= MAX_RAYS) {
                    break;
                }
                Vec3 dir = wariumAim(level, pos);
                if (dir != null) {
                    rays.add(new AutopilotNetwork.GunRay(part.getUniqueId(), clearOf(level, pos, dir), dir,
                            wariumSpeed(level, pos)));
                }
            }
        }
        return new AutopilotNetwork.GunSightPayload(frame.body(), frame.freedom(), frame.axis(), frame.forward(), rays,
                frame.arcs(), PilotLock.weaponsControl(level, core),
                WariumCompat.wholeWalker(level, core).stream().limit(256).toList());
    }

    /** The walker this structure belongs to, or null. */
    @Nullable
    private static WalkerCoreBlockEntity core(ServerLevel level, SubLevel parent) {
        SubLevel root = WariumCompat.root(level, parent);
        return PlotScan.find(root, WalkerCoreBlockEntity.class, WalkerCoreBlockEntity::isAssembled);
    }

    /**
     * The main sight's spot: along the pilot's look as far as the walker's swivels allow (relative to its body), up to
     * {@link #RANGE} blocks away.
     */
    static Vec3 lookSpot(ServerLevel level, ServerPlayer player, WalkerCoreBlockEntity core) {
        Vec3 eye = player.getEyePosition();
        // Seated on a structure, the player sits in its plot: bring the eyes out to where they are in the world.
        SubLevel seat = Sable.HELPER.getContaining(level, eye);
        if (seat != null) {
            eye = seat.logicalPose().transformPosition(eye);
        }
        Vec3 dir = player.getViewVector(1f);
        Frame frame = frame(level, core);
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (frame != null && body != null) {
            Pose3dc pose = body.logicalPose();
            dir = SightMath.constrain(dir, pose.transformNormal(frame.forward()), pose.transformNormal(frame.axis()),
                    frame.freedom());
            dir = SightMath.limit(dir, frame.arcs(), pose::transformNormal);
        }
        Vec3 end = eye.add(dir.scale(RANGE));
        // Past the walker's own body and turrets, and back to the world when it hits another structure.
        Set<UUID> own = new HashSet<>();
        if (body != null) {
            for (SubLevel p : WariumCompat.parts(level, WariumCompat.root(level, body))) {
                own.add(p.getUniqueId());
            }
        }
        Vec3 hit = SightRay.clip(level, eye, end, player, own, SubLevel::logicalPose);
        return hit == null ? end : hit;
    }

    // ---------------------------------------------------------------- Warium guns, for their dots

    private record WariumScan(long time, List<BlockPos> guns) {
    }

    private static final Map<UUID, WariumScan> WARIUM = new HashMap<>();

    private static boolean wariumGun(BlockState state) {
        if (smoke(state)) {
            return false;   // smoke launchers: where they aim does not matter
        }
        return state.is(WalkerGuns.SMALL) || state.is(WalkerGuns.MEDIUM) || state.is(WalkerGuns.LARGE)
                || state.is(WariumCompat.HEAVY) || state.is(WariumCompat.MISSILE)
                || state.is(WariumCompat.LIGHT) && !BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("_drum");
    }

    private static List<BlockPos> wariumGuns(ServerLevel level, SubLevel part) {
        long now = level.getGameTime();
        WariumScan scan = WARIUM.get(part.getUniqueId());
        if (scan != null && now - scan.time() < GUN_SCAN && now >= scan.time()) {
            return scan.guns();
        }
        List<BlockPos> found = new ArrayList<>();
        if (WariumCompat.present()) {
            BoundingBox3ic box = part.getPlot().getBoundingBox();
            for (BlockPos p : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
                BlockState state = level.getBlockState(p);
                if (!state.isAir() && wariumGun(state) && facing(state) != null) {
                    found.add(p.immutable());
                }
            }
        }
        WARIUM.put(part.getUniqueId(), new WariumScan(now, found));
        return found;
    }

    /** Where a Warium gun fires, in its plot: its facing, turned by its own aim (X / Z / Pitch) as Warium does. */
    @Nullable
    static Vec3 wariumAim(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        Direction facing = facing(state);
        if (facing == null) {
            return null;
        }
        Vec3 f = Vec3.atLowerCornerOf(facing.getNormal());
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !facing.getAxis().isHorizontal()) {
            return f;
        }
        CompoundTag data = be.getPersistentData();
        double x = data.getDouble("X");
        double z = data.getDouble("Z");
        double pitch = 0;
        double vx = 0;
        double vz = 0;
        if (Math.abs(f.x - x) < 1 || Math.abs(f.z - z) < 1) {
            pitch = data.getDouble("Pitch");
            vx = x + f.x;
            vz = z + f.z;
        }
        if (vx * vz == 0) {
            vx = f.x;
            vz = f.z;
        }
        Vec3 v = new Vec3(vx, pitch, vz);
        return v.lengthSqr() < 1.0e-6 ? f : v.normalize();
    }

    /**
     * A Warium gun's muzzle speed in blocks per tick, as its fire script sets it: a base per gun, more per barrel for
     * cannons, doubled for bullets and shells when Ritchie's Projectile Library is installed (as Warium does). Shell
     * types differ a little; the middle one is used. 0 if unknown.
     */
    static float wariumSpeed(ServerLevel level, BlockPos pos) {
        String id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
        BlockEntity be = level.getBlockEntity(pos);
        double barrels = be == null ? 0 : Math.max(0, be.getPersistentData().getDouble("Barrels"));
        double mv = net.neoforged.fml.ModList.get().isLoaded("ritchiesprojectilelib") ? 2.0 : 1.0;
        double speed = switch (id) {
            case "machine_gun", "heavy_machine_gun", "minigun" -> 9.0 * mv;
            case "light_machine_gun" -> 7.5 * mv;
            case "autocannon" -> (4.5 + barrels) * mv;
            case "light_autocannon", "rotary_auto_cannon" -> (5.0 + barrels / 1.5) * mv;
            case "battle_cannon_breech", "artillerybreech" -> (3.1 + barrels / 1.25) * mv;
            case "rocket_pod" -> 6.0;
            case "large_rocket_pod" -> 5.0;
            default -> 0.0;
        };
        return (float) speed;
    }

    /** A gun's ray starts past its own barrel: the first spot along it that is out of the gun's solid blocks. */
    static Vec3 clearOf(ServerLevel level, BlockPos gun, Vec3 dir) {
        Vec3 at = Vec3.atCenterOf(gun);
        for (int i = 1; i <= 40; i++) {
            Vec3 p = at.add(dir.scale(i * 0.25));
            BlockPos b = BlockPos.containing(p);
            if (!b.equals(gun) && level.getBlockState(b).isAir()) {
                return p;
            }
        }
        return at.add(dir.scale(10));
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
            } else if (warium == null && !smoke(state) && (state.is(WariumCompat.LIGHT) || state.is(WariumCompat.HEAVY)
                    || state.is(WariumCompat.MISSILE) || state.is(WalkerGuns.SMALL) || state.is(WalkerGuns.MEDIUM)
                    || state.is(WalkerGuns.LARGE))) {
                Direction facing = facing(state);
                if (facing != null) {
                    warium = new Gun(Vec3.atCenterOf(p), Vec3.atLowerCornerOf(facing.getNormal()), Vec3.atCenterOf(p), false);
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
                return new Gun(from, along, muzzle, true);
            }
        }
        return warium;
    }

    private static boolean smoke(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().contains("smoke");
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
