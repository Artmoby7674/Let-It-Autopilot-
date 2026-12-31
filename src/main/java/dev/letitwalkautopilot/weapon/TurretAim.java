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
import dev.letitwalkautopilot.util.Ballistics;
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
    private record Gun(Vec3 at, Vec3 dir, Vec3 muzzle, boolean cbc, List<BlockPos> blocks) {
    }

    private record Scan(long time, @Nullable Gun gun) {
    }

    private static final Map<UUID, Scan> GUNS = new HashMap<>();

    private TurretAim() {
    }

    static void forgetAll() {
        GUNS.clear();
        FRAMES.clear();
        WARIUM.clear();
        CORES.clear();
    }

    /**
     * What a turret may aim at: the lock ({@code lock}, moving {@code velocity} a tick) or else the spot under the
     * sight ({@code spot}); an Artillery gun takes neither and points along the aimer's look ({@code eye},
     * {@code dir}) instead. Any of them may be null when there is none.
     */
    record Aim(@Nullable Vec3 lock, Vec3 velocity, @Nullable Vec3 spot, @Nullable Vec3 eye, @Nullable Vec3 dir) {
        static Aim at(Vec3 point) {
            return new Aim(point, Vec3.ZERO, null, null, null);
        }
    }

    /** How far out an Artillery gun's barrel points along the look: far enough that the turret's offset is lost. */
    private static final double LOOK_FAR = 4096;

    /** Where a player's eyes are and which way they look, in the world (out of a seat on a structure). */
    static Vec3[] look(ServerLevel level, ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        SubLevel seat = Sable.HELPER.getContaining(level, eye);
        if (seat != null) {
            eye = seat.logicalPose().transformPosition(eye);
        }
        Vec3 look = AimPoints.look(player);   // the camera's own look, when the client sends it
        return new Vec3[]{eye, look != null ? look : player.getViewVector(1f)};
    }

    /** The type of the first gun on the turret {@code part} or on turrets riding it (Default with none). */
    static GunType typeFor(ServerLevel level, SubLevel part) {
        for (SubLevel p : WariumCompat.parts(level, part)) {
            if (gun(level, p) != null) {
                return GunSwivelBlockEntity.typeOf(p.getUniqueId());
            }
        }
        return GunType.DEFAULT;
    }

    /**
     * Whether a turret holds still for a pilot with this selection: it carries weapons of the list, but not the
     * selected one. A turret whose gun the list does not show (an autocannon, say) always follows the look: there is
     * no other way to aim it.
     */
    private static boolean holds(ServerLevel level, SubLevel part, String selected) {
        return PilotWeapons.armedTurret(level, part)
                && (selected.isEmpty() || !PilotWeapons.carries(level, part, selected));
    }

    /**
     * The new aim angle for a swivel (its BASE at {@code base} on {@code parent}, turning {@code part}), or NaN to
     * leave it as it is (no pilot, no gun on the turret, or the pilot has not selected a kind this turret carries).
     */
    static double aim(ServerLevel level, BlockPos base, Direction facing, SubLevel parent, SubLevel part,
                      double commanded) {
        SubLevel root = WariumCompat.root(level, parent);
        if (typeFor(level, part) == GunType.ARTILLERY) {
            // Artillery never tracks: it follows the pilot's look, whatever the autopilot or a lock is aiming at.
            WalkerCoreBlockEntity core = core(level, parent);
            ServerPlayer pilot = core == null ? null : WalkerPilots.pilot(level, core);
            if (pilot == null) {
                return Double.NaN;
            }
            String selected = PilotWeapons.selected(pilot);
            if (holds(level, part, selected)) {
                return Double.NaN;
            }
            Vec3[] look = look(level, pilot);
            return aimAt(level, base, facing, parent.logicalPose(), part, commanded,
                    new Aim(null, Vec3.ZERO, null, look[0], look[1]), null);
        }
        // The autopilot's target if it is shooting at something, otherwise where the pilot looks.
        Vec3 auto = WalkerGuns.target(level, root);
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
            if (holds(level, part, selected)) {
                return Double.NaN;
            }
            return aimAt(level, base, facing, parent.logicalPose(), part, commanded,
                    new Aim(null, Vec3.ZERO, lookSpot(level, pilot, core), null, null), null);
        }
        // A pilot's lock moves (Anti-Air guns lead it); the autopilot's own targets are taken as still.
        Vec3 velocity = PilotLock.point(root.getUniqueId()) != null ? PilotLock.velocity(root.getUniqueId()) : Vec3.ZERO;
        return aimAt(level, base, facing, parent.logicalPose(), part, commanded,
                new Aim(auto, velocity, null, null, null), null);
    }

    /**
     * The aim angle that turns a swivel's turret (its BASE at {@code base}, on something posed at {@code parentPose}:
     * identity for the world) so the gun on it, or on a turret further up, points at its aim, as its {@link GunType}
     * takes it: Default at the lock (or the sight's spot) with the shell's drop made up; Anti-Air the same but ahead of
     * a moving lock; Artillery straight along the look. With no gun found, the turret's {@code forward} side as built
     * points at the lock or spot instead; without that either, NaN.
     */
    static double aimAt(ServerLevel level, BlockPos base, Direction facing, Pose3dc parentPose, SubLevel part,
                        double commanded, Aim aim, @Nullable Direction forward) {
        Vec3 dirW = null;
        Vec3 target = aim.lock() != null ? aim.lock() : aim.spot();
        for (SubLevel p : WariumCompat.parts(level, part)) {
            Gun gun = gun(level, p);
            if (gun != null) {
                dirW = p.logicalPose().transformNormal(gun.dir());
                GunType type = GunSwivelBlockEntity.typeOf(p.getUniqueId());
                if (type == GunType.ARTILLERY) {
                    if (aim.eye() == null || aim.dir() == null) {
                        return Double.NaN;
                    }
                    target = aim.eye().add(aim.dir().scale(LOOK_FAR));   // no drop made up: the gunner sets it
                    break;
                }
                if (target == null) {
                    return Double.NaN;
                }
                Vec3 muzzleW = p.logicalPose().transformPosition(gun.muzzle());
                float speed;
                double drag;
                double gravity;
                if (!gun.cbc()) {
                    speed = wariumSpeed(level, BlockPos.containing(gun.at()));
                    drag = Ballistics.WARIUM_DRAG;
                    gravity = Ballistics.GRAVITY;
                } else if (CannonBallistics.of(level, p.getUniqueId(), gun.blocks()) instanceof CannonBallistics.Shot shot) {
                    speed = shot.speed();
                    drag = shot.drag();
                    gravity = shot.gravity();
                } else {
                    break;   // not firing AIO Shells: straight at it
                }
                if (type == GunType.ANTI_AIR && aim.lock() != null) {
                    target = lead(aim.lock(), aim.velocity(), muzzleW, speed, drag);
                }
                // Aim above the target by the shell's drop on the way, so it comes down on it.
                target = Ballistics.aimPoint(muzzleW, target, speed, drag, gravity);
                break;
            }
        }
        if (target == null) {
            return Double.NaN;
        }
        if (dirW == null) {
            if (forward == null) {
                return Double.NaN;
            }
            dirW = part.logicalPose().transformNormal(Vec3.atLowerCornerOf(forward.getNormal()));
        }
        Vector3d axisLocal = new Vector3d(facing.getStepX(), facing.getStepY(), facing.getStepZ());
        Vector3d axis = parentPose.transformNormal(new Vector3d(axisLocal)).normalize();
        Vec3 pivot = parentPose.transformPosition(Vec3.atCenterOf(base));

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

    /** Where to aim to meet a target at {@code at} moving {@code velocity} a tick (itself when it is still). */
    static Vec3 lead(Vec3 at, Vec3 velocity, Vec3 muzzle, double speed, double drag) {
        if (velocity.lengthSqr() < 1.0e-6 || speed <= 0) {
            return at;
        }
        Vec3 lead = at;
        for (int i = 0; i < 4; i++) {
            double ticks = Ballistics.flightTicks(lead.distanceTo(muzzle), speed, drag);
            if (Double.isNaN(ticks)) {
                return at;
            }
            lead = at.add(velocity.scale(ticks));
        }
        return lead;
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
            arcs.add(arc(level, container, swivel, f, on.logicalPose(), bodyPose, axis));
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
            SightMath.Arc arc = arc(level, container, swivel, f, on.logicalPose(), bodyPose, axis);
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

    /**
     * The angle limits of these swivels (bound to one controller) in the space of {@code bodyPose}: what the turrets
     * stand on, or the world (identity) for turrets on the ground. For the controller user's limit ghost.
     */
    static List<SightMath.Arc> arcs(ServerLevel level, List<GunSwivelBlockEntity> swivels, Pose3dc bodyPose) {
        dev.ryanhcode.sable.api.sublevel.SubLevelContainer container =
                dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level);
        List<SightMath.Arc> arcs = new ArrayList<>();
        for (GunSwivelBlockEntity swivel : swivels) {
            if (swivel.turret() == null) {
                continue;
            }
            SubLevel on = Sable.HELPER.getContaining(level, swivel.getBlockPos());
            Pose3dc onPose = on == null ? WORLD_POSE : on.logicalPose();
            Direction f = swivel.getBlockState().getValue(GunSwivelBlock.FACING);
            Vec3 axis = bodyPose.transformNormalInverse(onPose.transformNormal(Vec3.atLowerCornerOf(f.getNormal())))
                    .normalize();
            arcs.add(arc(level, container, swivel, f, onPose, bodyPose, axis));
        }
        return SightMath.merge(arcs);
    }

    /**
     * The part carrying the Create Big Cannons cannon whose muzzle is within {@code reach} of {@code pos} (among
     * cannons the sights have found), or null.
     */
    @Nullable
    static UUID cannonNear(ServerLevel level, Vec3 pos, double reach) {
        dev.ryanhcode.sable.api.sublevel.SubLevelContainer container =
                dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level);
        if (container == null) {
            return null;
        }
        UUID best = null;
        double bestSq = reach * reach;
        for (Map.Entry<UUID, Scan> e : GUNS.entrySet()) {
            Gun gun = e.getValue().gun();
            if (gun == null || !gun.cbc()) {
                continue;
            }
            SubLevel part = container.getSubLevel(e.getKey());
            if (part == null || part.isRemoved()) {
                continue;
            }
            double d = part.logicalPose().transformPosition(gun.muzzle()).distanceToSqr(pos);
            if (d < bestSq) {
                bestSq = d;
                best = e.getKey();
            }
        }
        return best;
    }

    /** The world's own pose: no move, no turn. */
    static final Pose3dc WORLD_POSE = new dev.ryanhcode.sable.companion.math.Pose3d();

    /** Cosine of how far past a swivel's limit a target may be and still be shot at (about 3 degrees). */
    private static final double LIMIT_SLACK = 0.9986;

    /**
     * How far a swivel's guns may turn, in the body's space: about its axis, from the way its gun was built (the gun's
     * direction in its turret, which lines up with the part under the swivel when the turret is at 0).
     */
    private static SightMath.Arc arc(ServerLevel level,
                                     @Nullable dev.ryanhcode.sable.api.sublevel.SubLevelContainer container,
                                     GunSwivelBlockEntity swivel, Direction facing, Pose3dc onPose, Pose3dc bodyPose,
                                     Vec3 axis) {
        SubLevel turret = container == null ? null : container.getSubLevel(swivel.turret());
        Vec3 zero = Vec3.ZERO;
        double sign = 1;
        if (turret != null) {
            sign = positiveWay(level, facing, turret);
            for (SubLevel p : WariumCompat.parts(level, turret)) {
                Gun gun = gun(level, p);
                if (gun != null) {
                    zero = bodyPose.transformNormalInverse(onPose.transformNormal(gun.dir()));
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
        List<AutopilotNetwork.GunRay> rays = rays(level, WariumCompat.parts(level, WariumCompat.root(level, body)));
        return new AutopilotNetwork.GunSightPayload(frame.body(), frame.freedom(), frame.axis(), frame.forward(), rays,
                frame.arcs(), PilotLock.weaponsControl(level, core),
                WariumCompat.wholeWalker(level, core).stream().limit(256).toList(), false);
    }

    /** A ray for every gun on these parts (in its part's space, from just past its muzzle). */
    static List<AutopilotNetwork.GunRay> rays(ServerLevel level, Iterable<SubLevel> parts) {
        List<AutopilotNetwork.GunRay> rays = new ArrayList<>();
        for (SubLevel part : parts) {
            Gun cannon = gun(level, part);
            if (cannon != null && cannon.cbc() && rays.size() < MAX_RAYS) {
                // Speed, drag and gravity of the AIO Shell, when that is what it fires (unknown otherwise).
                CannonBallistics.Shot shot = CannonBallistics.of(level, part.getUniqueId(), cannon.blocks());
                rays.add(new AutopilotNetwork.GunRay(part.getUniqueId(), cannon.muzzle().add(cannon.dir().scale(0.75)),
                        cannon.dir(), shot == null ? 0f : shot.speed(), "cbc",
                        shot == null ? (float) Ballistics.DRAG : shot.drag(),
                        shot == null ? (float) Ballistics.GRAVITY : shot.gravity(),
                        GunSwivelBlockEntity.typeOf(part.getUniqueId()).ordinal()));
            }
            for (BlockPos pos : wariumGuns(level, part)) {
                if (rays.size() >= MAX_RAYS) {
                    break;
                }
                Vec3 dir = wariumAim(level, pos);
                if (dir != null) {
                    rays.add(new AutopilotNetwork.GunRay(part.getUniqueId(), clearOf(level, pos, dir), dir,
                            wariumSpeed(level, pos),
                            BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString(),
                            (float) Ballistics.WARIUM_DRAG, (float) Ballistics.GRAVITY,
                            GunSwivelBlockEntity.typeOf(part.getUniqueId()).ordinal()));
                }
            }
        }
        return rays;
    }

    /** The walker this structure belongs to, or null. */
    @Nullable
    private static WalkerCoreBlockEntity core(ServerLevel level, SubLevel parent) {
        SubLevel root = WariumCompat.vehicle(level, parent);
        long now = level.getGameTime();
        CoreAt at = CORES.get(root.getUniqueId());
        if (at == null || now < at.time() || now - at.time() >= CORE_SCAN) {
            WalkerCoreBlockEntity found = PlotScan.find(root, WalkerCoreBlockEntity.class, WalkerCoreBlockEntity::isAssembled);
            if (CORES.size() > 2048) {
                CORES.clear();
            }
            at = new CoreAt(now, found == null ? null : found.getBlockPos().immutable());
            CORES.put(root.getUniqueId(), at);
        }
        return at.pos() != null && level.getBlockEntity(at.pos()) instanceof WalkerCoreBlockEntity core
                && core.isAssembled() ? core : null;
    }

    /** Where each vehicle's Walker Core is (null: it has none), looked for again every second. */
    private record CoreAt(long time, @Nullable BlockPos pos) {
    }

    private static final Map<UUID, CoreAt> CORES = new HashMap<>();
    private static final long CORE_SCAN = 20;

    /**
     * The main sight's spot: along the pilot's look as far as the walker's swivels allow (relative to its body), up to
     * {@link #RANGE} blocks away.
     */
    static Vec3 lookSpot(ServerLevel level, ServerPlayer player, WalkerCoreBlockEntity core) {
        // Where the centre of the pilot's screen is (their camera ray), when their client sends it.
        Vec3 aimed = AimPoints.of(player);
        if (aimed != null) {
            return aimed;
        }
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
        return dev.letitwalkautopilot.data.WeaponProfiles.of(state) != null
                || state.is(WariumCompat.HEAVY) || state.is(WariumCompat.MISSILE) || state.is(WariumCompat.HARDPOINT)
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
            PlotScan.forEach(part, (p, state) -> {
                if (wariumGun(state) && facing(state) != null) {
                    found.add(p.immutable());
                }
            });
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
        if (be == null || !facing.getAxis().isHorizontal() || WalkerGuns.straightOnly(level, pos)) {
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
        BlockState state = level.getBlockState(pos);
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        BlockEntity be = level.getBlockEntity(pos);
        net.minecraft.nbt.CompoundTag data = be == null ? new net.minecraft.nbt.CompoundTag() : be.getPersistentData();
        double mv = net.neoforged.fml.ModList.get().isLoaded("ritchiesprojectilelib") ? 2.0 : 1.0;
        // Longer guns shoot faster: Warium counts the barrel blocks in a row in front of the gun as it fires.
        double speed = switch (id) {
            case "machine_gun", "heavy_machine_gun", "minigun" -> 9.0 * mv;
            case "light_machine_gun" -> 7.5 * mv;
            case "autocannon" -> (4.5 + barrels(level, pos, state, AC_BARREL, null, 5)) * mv;
            case "light_autocannon" -> (5.0 + barrels(level, pos, state, AC_BARREL, null, 5) / 1.5) * mv;
            case "rotary_auto_cannon" -> (5.0 + barrels(level, pos, state, null, "rac_barrel", 5) / 1.5) * mv;
            case "battle_cannon_breech" -> ((data.getBoolean("AP") ? 3.3 : data.getBoolean("SOLID") ? 3.2 : 3.0)
                    + barrels(level, pos, state, BC_BARREL, null, 10) / 1.25) * mv;
            case "artillerybreech" -> ((data.getBoolean("AP") ? 3.2 : 3.0)
                    + barrels(level, pos, state, null, "artillery_barrel", 10) / 1.25) * mv;
            case "rocket_pod" -> 6.0;
            case "large_rocket_pod" -> 5.0;
            case "fire_spear_missile_hardpoint" -> 6.0;   // unguided; the guided spears steer themselves
            default -> 0.0;
        };
        return (float) speed;
    }

    private static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> AC_BARREL =
            net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("wariumce", "acbarrel"));
    private static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> BC_BARREL =
            net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("wariumce", "bcbarrel"));

    /**
     * How many barrel blocks (in {@code tag}, or the Warium block {@code block}) a gun has in a row in front of it, as
     * Warium counts them when firing: the first, then up to {@code more} after it. 0 when it has none (it cannot fire).
     */
    private static int barrels(ServerLevel level, BlockPos pos, BlockState state,
                               @Nullable net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> tag,
                               @Nullable String block, int more) {
        Direction facing = facing(state);
        if (facing == null) {
            return 0;
        }
        int n = 0;
        for (int i = 1; i <= more + 1; i++) {
            BlockState b = level.getBlockState(pos.relative(facing, i));
            boolean barrel = tag != null ? b.is(tag)
                    : BuiltInRegistries.BLOCK.getKey(b.getBlock()).equals(
                            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("wariumce", block));
            if (!barrel) {
                break;
            }
            n++;
        }
        return n;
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
        if (scan != null && now >= scan.time() && now - scan.time() < GUN_SCAN) {
            Gun gun = scan.gun();
            if (gun == null || !gun.cbc() || !gun.blocks().isEmpty() || now == scan.time()) {
                return gun;
            }
            // A cannon on a mount turns with it: where it points now, not when it was found.
            var held = BigCannonGuns.mounted(level, part);
            if (held != null) {
                return new Gun(held.breech(), held.dir(), held.muzzle(), true, List.of());
            }
        }
        Gun gun = findGun(level, part);
        if (GUNS.size() > 2048) {
            GUNS.clear();
        }
        GUNS.put(part.getUniqueId(), new Scan(now, gun));
        return gun;
    }

    @Nullable
    private static Gun findGun(ServerLevel level, SubLevel part) {
        List<BlockPos> cannon = new ArrayList<>();
        BlockPos[] breech = {null};
        Gun[] warium = {null};
        // Only the structure's non-empty chunk sections, not its whole bounding box.
        PlotScan.forEach(part, (p, state) -> {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (CBC.equals(id.getNamespace()) && cannonPart(id.getPath())) {
                cannon.add(p.immutable());
                if (breech[0] == null && id.getPath().contains("breech")) {
                    breech[0] = p.immutable();
                }
            } else if (warium[0] == null && !smoke(state) && (state.is(WariumCompat.LIGHT) || state.is(WariumCompat.HEAVY)
                    || state.is(WariumCompat.MISSILE) || state.is(WariumCompat.HARDPOINT)
                    || dev.letitwalkautopilot.data.WeaponProfiles.of(state) != null)) {
                Direction facing = facing(state);
                if (facing != null) {
                    warium[0] = new Gun(Vec3.atCenterOf(p), Vec3.atLowerCornerOf(facing.getNormal()), Vec3.atCenterOf(p), false,
                            List.of());
                }
            }
        });
        if (!cannon.isEmpty()) {
            // Create Big Cannons' own idea of the cannon: right with several side by side and any kind of breech.
            var standing = BigCannonGuns.standing(level, part);
            if (standing != null) {
                return new Gun(standing.breech(), standing.dir(), standing.muzzle(), true, List.copyOf(cannon));
            }
        }
        // An autocannon.
        BlockPos breechPos = breech[0];
        if (breechPos != null && cannon.size() > 1) {
            // A cannon fires from its breech along its barrel: towards the middle of its other blocks.
            Vec3 mid = Vec3.ZERO;
            int n = 0;
            for (BlockPos p : cannon) {
                if (!p.equals(breechPos)) {
                    mid = mid.add(Vec3.atCenterOf(p));
                    n++;
                }
            }
            Vec3 from = Vec3.atCenterOf(breechPos);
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
                return new Gun(from, along, muzzle, true, List.copyOf(cannon));
            }
        }
        if (warium[0] == null) {
            // A cannon held by a cannon mount is no longer blocks.
            var held = BigCannonGuns.mounted(level, part);
            if (held != null) {
                return new Gun(held.breech(), held.dir(), held.muzzle(), true, List.of());
            }
        }
        return warium[0];
    }

    private static boolean smoke(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().contains("smoke");
    }

    /** Blocks of the cannon itself (not mounts, shells or charges sitting on the turret). */
    private static boolean cannonPart(String path) {
        return path.contains("barrel") || path.contains("chamber") || path.contains("breech")
                || path.contains("recoil_spring") || path.contains("cannon_end");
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
