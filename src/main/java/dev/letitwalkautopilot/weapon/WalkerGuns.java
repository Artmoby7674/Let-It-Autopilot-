package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.util.Steering;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * An Aggressive autopilot's guns: it picks a target, aims the WariumCE guns on its walker (and its turrets) at it and
 * fires the ones that are not overkill for it, with no wiring.
 *
 * Guns come in three sizes (block tags letitwalk_autopilot:warium/fire_small, fire_medium, fire_large), and each
 * target unlocks sizes up to its own:
 *  - players and mobs: small guns (machine guns, minigun);
 *  - a walker clearly smaller than this one: also medium guns (autocannons, rocket pods);
 *  - a walker about this one's size or bigger: everything, cannons and artillery too.
 *
 * Targets: a wild mech goes for the nearest player (the walker they pilot, if they pilot one). A player's mech goes
 * for wild aggressive mechs first, then hostile mobs.
 *
 * Warium guns aim on their own within a cone in front of them (Warium's own X / Z / Pitch aim data), so a fixed gun
 * still tracks a target a little; gun swivels turn the turrets towards the target too (see {@link TurretAim}).
 */
public final class WalkerGuns {
    static final TagKey<Block> SMALL = tag("warium/fire_small");
    static final TagKey<Block> MEDIUM = tag("warium/fire_medium");
    static final TagKey<Block> LARGE = tag("warium/fire_large");
    /** Guns fired by a redstone pulse (cannons, rocket pods) rather than by holding a signal. */
    static final TagKey<Block> PULSE = tag("warium/fire_pulse");

    private static final int TIER_SMALL = 1;
    private static final int TIER_MEDIUM = 2;
    private static final int TIER_LARGE = 3;
    /** Range of each gun size, in blocks (index = tier). */
    private static final double[] RANGE = {0, 64, 96, 160};
    /** A target walker counts as "clearly smaller" below this share of this walker's size. */
    private static final double SMALLER = 0.6;
    /** Furthest a gun turns its aim off its facing: tan of about 40 degrees. */
    private static final double CONE = 0.84;
    private static final double MAX_PITCH = 2.5;
    /** How long a held trigger lasts (the guns are serviced every few ticks). */
    private static final int HOLD = 6;
    /** Least time between two pulses to the same cannon. */
    private static final int PULSE_GAP = 10;
    private static final int SCAN_INTERVAL = 200;
    private static final int TARGET_TTL = 10;
    private static final int WILD_TTL = 40;

    record Gun(BlockPos pos, int tier, boolean pulse) {
    }

    private record Scan(long time, List<Gun> guns) {
    }

    /** What a walker is shooting at: where to aim, and which gun sizes it allows. */
    public record Target(Vec3 point, int tier, @Nullable UUID walker) {
    }

    private record Wild(ServerLevel level, UUID root, Vec3 centre, double size, long time) {
    }

    private record Aim(Vec3 point, long time) {
    }

    private static final Map<UUID, Scan> GUNS = new HashMap<>();
    /** Wild aggressive mechs seen lately, by their root structure. */
    private static final Map<UUID, Wild> WILD = new HashMap<>();
    /** Each walker's current target point, by its root structure (read by the gun swivels). */
    private static final Map<UUID, Aim> TARGETS = new HashMap<>();
    private static final Map<BlockPos, Long> PULSED = new HashMap<>();

    private WalkerGuns() {
    }

    private static TagKey<Block> tag(String path) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("letitwalk_autopilot", path));
    }

    /**
     * Called by an autopilot every few ticks. {@code fire}: whether its guns may shoot (Aggressive, and not handed
     * to a pilot unless Gun Override is on).
     */
    public static void tick(ServerLevel level, WalkerCoreBlockEntity core, boolean wild, boolean aggressive,
                            boolean fire) {
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (body == null) {
            return;
        }
        SubLevel root = WariumCompat.root(level, body);
        long now = level.getGameTime();
        Vec3 centre = centre(root);
        double size = Math.max(2.0, Steering.size(root));
        if (wild && aggressive) {
            WILD.put(root.getUniqueId(), new Wild(level, root.getUniqueId(), centre, size, now));
        }
        if (PilotLock.point(root.getUniqueId()) != null) {
            return;   // the pilot locked a target: only their selected kind fires, at it (see PilotWeapons)
        }
        if (!fire) {
            TARGETS.remove(root.getUniqueId());
            return;
        }
        List<SubLevel> parts = WariumCompat.parts(level, root);
        boolean any = false;
        for (SubLevel part : parts) {
            if (!guns(level, part).isEmpty()) {
                any = true;
                break;
            }
        }
        if (!any) {
            TARGETS.remove(root.getUniqueId());
            return;
        }
        Target target = wild ? targetForWild(level, centre, size) : targetForOwned(level, root, centre, size);
        if (target == null) {
            TARGETS.remove(root.getUniqueId());
            return;
        }
        TARGETS.put(root.getUniqueId(), new Aim(target.point(), now));
        for (SubLevel part : parts) {
            Pose3dc pose = part.logicalPose();
            for (Gun gun : guns(level, part)) {
                if (gun.tier() <= target.tier()) {
                    aimAndFire(level, pose, gun, target.point(), now);
                }
            }
        }
    }

    /** A pilot's lock (see PilotLock) is this walker's target: its swivels turn to it. */
    static void lockTarget(UUID root, Vec3 point, long now) {
        TARGETS.put(root, new Aim(point, now));
    }

    static boolean inRange(Pose3dc pose, Gun gun, Vec3 target) {
        return target.distanceTo(pose.transformPosition(Vec3.atCenterOf(gun.pos()))) <= RANGE[gun.tier()];
    }

    /** Where this walker's guns are aimed now (for its turrets), or null when it has no target. */
    @Nullable
    static Vec3 target(ServerLevel level, SubLevel root) {
        Aim aim = TARGETS.get(root.getUniqueId());
        if (aim == null) {
            return null;
        }
        if (level.getGameTime() - aim.time() > TARGET_TTL) {
            TARGETS.remove(root.getUniqueId());
            return null;
        }
        return aim.point();
    }

    // ---------------------------------------------------------------- targets

    @Nullable
    private static Target targetForWild(ServerLevel level, Vec3 centre, double size) {
        ServerPlayer best = null;
        double bestDist = RANGE[TIER_LARGE] * RANGE[TIER_LARGE];
        for (ServerPlayer player : level.players()) {
            if (!player.isAlive() || player.isSpectator() || player.isCreative()) {
                continue;
            }
            double d = player.position().distanceToSqr(centre);
            if (d < bestDist) {
                bestDist = d;
                best = player;
            }
        }
        if (best == null) {
            return null;
        }
        WalkerCoreBlockEntity piloted = WalkerPilots.coreOf(best);
        if (piloted != null) {
            SubLevel their = Sable.HELPER.getContaining(level, piloted.getBlockPos());
            if (their != null) {
                SubLevel theirRoot = WariumCompat.root(level, their);
                return walkerTarget(centre(theirRoot), Math.max(2.0, Steering.size(theirRoot)), size,
                        theirRoot.getUniqueId());
            }
        }
        return entityTarget(best, centre);
    }

    @Nullable
    private static Target targetForOwned(ServerLevel level, SubLevel root, Vec3 centre, double size) {
        Wild bestWild = null;
        double bestDist = RANGE[TIER_LARGE] * RANGE[TIER_LARGE];
        for (Iterator<Wild> it = WILD.values().iterator(); it.hasNext(); ) {
            Wild w = it.next();
            if (w.level().getGameTime() - w.time() > WILD_TTL) {
                it.remove();
                continue;
            }
            if (w.level() != level || w.root().equals(root.getUniqueId())) {
                continue;
            }
            double d = w.centre().distanceToSqr(centre);
            if (d < bestDist) {
                bestDist = d;
                bestWild = w;
            }
        }
        if (bestWild != null) {
            return walkerTarget(bestWild.centre(), bestWild.size(), size, bestWild.root());
        }
        double r = RANGE[TIER_SMALL];
        Mob bestMob = null;
        bestDist = r * r;
        for (Mob mob : level.getEntitiesOfClass(Mob.class, new AABB(centre, centre).inflate(r),
                m -> m instanceof Enemy && m.isAlive())) {
            double d = mob.position().distanceToSqr(centre);
            if (d < bestDist) {
                bestDist = d;
                bestMob = mob;
            }
        }
        return bestMob == null ? null : entityTarget(bestMob, centre);
    }

    private static Target entityTarget(LivingEntity entity, Vec3 from) {
        Vec3 point = entity.getBoundingBox().getCenter();
        return point.distanceTo(from) <= RANGE[TIER_SMALL] + 8 ? new Target(point, TIER_SMALL, null)
                : new Target(point, 0, null);   // out of small-gun range: aim, but nothing may fire yet
    }

    private static Target walkerTarget(Vec3 point, double theirSize, double ourSize, UUID walker) {
        int tier = theirSize < ourSize * SMALLER ? TIER_MEDIUM : TIER_LARGE;
        return new Target(point, tier, walker);
    }

    private static Vec3 centre(SubLevel sub) {
        var bb = sub.boundingBox();   // already in world space
        return new Vec3((bb.minX() + bb.maxX()) / 2, (bb.minY() + bb.maxY()) / 2, (bb.minZ() + bb.maxZ()) / 2);
    }

    // ---------------------------------------------------------------- aim and fire

    private static void aimAndFire(ServerLevel level, Pose3dc pose, Gun gun, Vec3 target, long now) {
        Vec3 from = pose.transformPosition(Vec3.atCenterOf(gun.pos()));
        if (target.distanceTo(from) > RANGE[gun.tier()]) {
            return;
        }
        if (aim(level, pose, gun.pos(), target)) {
            fire(level, gun, now);
        }
    }

    /**
     * Turns a Warium gun's own aim (X / Z / Pitch) towards {@code target}, as far as its cone allows. True when it
     * then points at the target.
     */
    static boolean aim(ServerLevel level, Pose3dc pose, BlockPos pos, Vec3 target) {
        BlockState state = level.getBlockState(pos);
        Direction facing = facing(state);
        BlockEntity be = level.getBlockEntity(pos);
        if (facing == null || be == null) {
            return false;
        }
        Vec3 from = pose.transformPosition(Vec3.atCenterOf(pos));
        // Into the gun's own (plot) space, where Warium reads its aim.
        Vec3 local = pose.transformNormalInverse(target.subtract(from));
        Vec3 f = Vec3.atLowerCornerOf(facing.getNormal());
        double along = local.dot(f);
        if (along <= 1.0e-3) {
            return false;   // behind the gun
        }
        CompoundTag data = be.getPersistentData();
        if (!facing.getAxis().isHorizontal()) {
            // A gun pointing up or down cannot be aimed by Warium; it is on target only straight ahead.
            return along / local.length() > 0.97;
        }
        // Warium fires along (facing + X, Pitch, facing + Z): scale the direction so its facing part is 1.
        Vec3 v = local.scale(1.0 / along);
        double x = v.x - f.x;
        double z = v.z - f.z;
        double lateral = Math.hypot(x, z);
        boolean onTarget = lateral <= CONE && Math.abs(v.y) <= MAX_PITCH;
        if (lateral > CONE) {
            x *= CONE / lateral;
            z *= CONE / lateral;
        }
        double pitch = Math.max(-MAX_PITCH, Math.min(MAX_PITCH, v.y));
        if (Math.abs(data.getDouble("X") - x) > 1.0e-3 || Math.abs(data.getDouble("Z") - z) > 1.0e-3
                || Math.abs(data.getDouble("Pitch") - pitch) > 1.0e-3) {
            data.putDouble("X", x);
            data.putDouble("Z", z);
            data.putDouble("Pitch", pitch);
            be.setChanged();
        }
        return onTarget;
    }

    /** Fires a gun: a pulse for cannons and rocket pods (at most every PULSE_GAP ticks), a held signal for the rest. */
    static void fire(ServerLevel level, Gun gun, long now) {
        if (gun.pulse()) {
            Long last = PULSED.get(gun.pos());
            if (last != null && now - last < PULSE_GAP && now >= last) {
                return;
            }
            PULSED.put(gun.pos(), now);
            GunTrigger.hold(level, gun.pos(), now);
            level.neighborChanged(gun.pos(), level.getBlockState(gun.pos()).getBlock(), gun.pos());
            GunTrigger.release(level, gun.pos());
        } else {
            GunTrigger.hold(level, gun.pos(), now + HOLD);
        }
    }

    /** The Warium guns on a structure, by size, looked for again every few seconds. */
    static List<Gun> guns(ServerLevel level, SubLevel part) {
        long now = level.getGameTime();
        Scan scan = GUNS.get(part.getUniqueId());
        if (scan != null && now - scan.time() < SCAN_INTERVAL && now >= scan.time()) {
            return scan.guns();
        }
        List<Gun> found = new ArrayList<>();
        if (WariumCompat.present()) {
            BoundingBox3ic box = part.getPlot().getBoundingBox();
            for (BlockPos p : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(),
                    box.maxZ())) {
                BlockState state = level.getBlockState(p);
                if (state.isAir()) {
                    continue;
                }
                int tier = state.is(LARGE) ? TIER_LARGE : state.is(MEDIUM) ? TIER_MEDIUM : state.is(SMALL) ? TIER_SMALL : 0;
                if (tier > 0) {
                    found.add(new Gun(p.immutable(), tier, state.is(PULSE)));
                }
            }
        }
        GUNS.put(part.getUniqueId(), new Scan(now, found));
        return found;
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
