package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.util.Steering;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import dev.letitwalkautopilot.util.SightRay;
import net.minecraft.world.entity.Entity;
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
import java.util.HashSet;
import java.util.Iterator;
import java.util.Optional;
import java.util.Set;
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

    private static final int TIER_SMALL = 1;
    private static final int TIER_MEDIUM = 2;
    private static final int TIER_LARGE = 3;
    /** A target walker counts as "clearly smaller" below this share of this walker's size. */
    private static final double SMALLER = 0.6;
    /** Furthest a gun turns its aim off its facing: tan of about 40 degrees. */
    private static final double CONE = 0.84;
    private static final double MAX_PITCH = 2.5;
    private static final int SCAN_INTERVAL = 200;
    private static final int TARGET_TTL = 10;
    private static final int WILD_TTL = 40;
    /** Longest a shell is followed when checking a shot (10 seconds). */
    private static final int SHOT_TICKS = 200;

    /** A gun and its settings from its weapon profile (data/.../letitwalk_autopilot/weapons). */
    record Gun(BlockPos pos, int tier, boolean pulse, double range, int pulseGap, int hold) {
    }

    private record Scan(long time, List<Gun> guns) {
    }

    /**
     * What a walker is shooting at: where to aim, which gun sizes it allows, and what counts as hitting it (a
     * structure, by its root, or an entity).
     */
    public record Target(Vec3 point, int tier, @Nullable UUID walker, @Nullable Entity entity) {
    }

    private record Wild(ServerLevel level, UUID root, Vec3 centre, double size, long time) {
    }

    private record Aim(Vec3 point, long time) {
    }

    private static final Map<UUID, Scan> GUNS = new HashMap<>();
    /** Wild aggressive mechs seen lately, by their root structure. */
    private static final Map<UUID, Wild> WILD = new HashMap<>();

    /** A walker (by root sub-level) another one is fighting, and when that was last confirmed. */
    private record Foe(UUID walker, long time) {
    }

    /** Per walker: the walker that last shot it. It fights back, wherever that one is (within PURSUE_RANGE). */
    private static final Map<UUID, Foe> PROVOKED = new HashMap<>();
    /** Per owned walker: the walker it is fighting, so it keeps after it when it gets out of gun range. */
    private static final Map<UUID, Foe> ENGAGED = new HashMap<>();
    /** How long a hit keeps a walker after its attacker, in ticks (renewed by every hit). */
    private static final int PROVOKE_TTL = 20 * 60;
    /** How long an owned walker keeps after a foe it no longer sees as a target. */
    private static final int ENGAGE_TTL = 20 * 30;
    /** A fight is dropped once the two walkers are this far apart. */
    private static final double PURSUE_RANGE = 256;
    /** A pursuing walker walks until it is this share of its longest gun's range from its foe. */
    private static final double PURSUE_STOP = 0.75;
    /** Each walker's current target point, by its root structure (read by the gun swivels). */
    private static final Map<UUID, Aim> TARGETS = new HashMap<>();
    private static final Map<BlockPos, Long> PULSED = new HashMap<>();

    private WalkerGuns() {
    }

    static void forgetAll() {
        GUNS.clear();
        WILD.clear();
        PROVOKED.clear();
        ENGAGED.clear();
        TARGETS.clear();
        PULSED.clear();
    }

    private static TagKey<Block> tag(String path) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("letitwalk_autopilot", path));
    }

    /**
     * Called by an autopilot every few ticks. {@code fire}: whether its guns may shoot (Aggressive, and not handed
     * to a pilot unless the autopilot is in Guard).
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
        Target target = provokedTarget(level, root, centre, size, now);
        if (target == null) {
            target = wild ? targetForWild(level, centre, size) : targetForOwned(level, root, centre, size, now);
        }
        if (!wild && target != null && target.walker() != null) {
            ENGAGED.put(root.getUniqueId(), new Foe(target.walker(), now));
        }
        if (target == null) {
            TARGETS.remove(root.getUniqueId());
            return;
        }
        TARGETS.put(root.getUniqueId(), new Aim(target.point(), now));
        Set<UUID> own = own(parts);
        for (SubLevel part : parts) {
            Pose3dc pose = part.logicalPose();
            for (Gun gun : guns(level, part)) {
                if (gun.tier() <= target.tier()) {
                    aimAndFire(level, body, part, pose, gun, target, own, now);
                }
            }
        }
    }

    /** A pilot's lock (see PilotLock) is this walker's target: its swivels turn to it. */
    static void lockTarget(UUID root, Vec3 point, long now) {
        TARGETS.put(root, new Aim(point, now));
    }

    static boolean inRange(Pose3dc pose, Gun gun, Vec3 target) {
        return target.distanceTo(pose.transformPosition(Vec3.atCenterOf(gun.pos()))) <= gun.range();
    }

    /** Where the guns of the walker {@code any} belongs to are aimed now, or null when it has no target. */
    @Nullable
    public static Vec3 targetOf(ServerLevel level, SubLevel any) {
        return target(level, WariumCompat.root(level, any));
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

    /** Root structures of the walkers whose guns are aimed at something now. */
    static Set<UUID> aiming() {
        return Set.copyOf(TARGETS.keySet());
    }

    // ---------------------------------------------------------------- targets

    @Nullable
    private static Target targetForWild(ServerLevel level, Vec3 centre, double size) {
        ServerPlayer best = null;
        double bestDist = dev.letitwalkautopilot.data.WeaponProfiles.maxRange()
                * dev.letitwalkautopilot.data.WeaponProfiles.maxRange();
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

    /** The walker that shot this one, while the hit is fresh and it is still around and within reach. */
    @Nullable
    private static Target provokedTarget(ServerLevel level, SubLevel root, Vec3 centre, double size, long now) {
        Foe foe = PROVOKED.get(root.getUniqueId());
        if (foe == null) {
            return null;
        }
        SubLevel them = foe.walker().equals(root.getUniqueId()) ? null : walker(level, foe.walker());
        if (now - foe.time() > PROVOKE_TTL || them == null || centre(them).distanceTo(centre) > PURSUE_RANGE) {
            PROVOKED.remove(root.getUniqueId());
            return null;
        }
        return walkerTarget(centre(them), Math.max(2.0, Steering.size(them)), size, foe.walker());
    }

    /** A loaded sub-level by id, or null. */
    @Nullable
    private static SubLevel walker(ServerLevel level, UUID id) {
        dev.ryanhcode.sable.api.sublevel.SubLevelContainer container =
                dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level);
        SubLevel sub = container == null ? null : container.getSubLevel(id);
        return sub == null || sub.isRemoved() ? null : sub;
    }

    /** The middle of a walker by its root sub-level id, or null if it is gone. */
    @Nullable
    public static Vec3 walkerCentre(ServerLevel level, UUID root) {
        SubLevel sub = walker(level, root);
        return sub == null ? null : centre(sub);
    }

    /** The body any part (turret, leg) belongs to; the part itself if it is a body. */
    public static SubLevel vehicle(ServerLevel level, SubLevel any) {
        return WariumCompat.vehicle(level, any);
    }

    /** The body a part (turret) belongs to; the part itself if it is a body. */
    public static SubLevel walkerRoot(ServerLevel level, SubLevel any) {
        return WariumCompat.root(level, any);
    }

    /**
     * The walker {@code any} belongs to was shot by the walker {@code attacker}: it fights back, unless the two
     * belong to friends (the same player, party or allied parties): then it was friendly fire.
     */
    public static void provoke(ServerLevel level, SubLevel any, UUID attacker) {
        UUID root = WariumCompat.root(level, any).getUniqueId();
        SubLevel them = walker(level, attacker);
        if (them != null && dev.letitwalkautopilot.compat.WalkerOwners.friendlyWalkers(level, any, them)) {
            return;
        }
        if (!root.equals(attacker)) {
            PROVOKED.put(root, new Foe(attacker, level.getGameTime()));
        }
    }

    /**
     * The walker (by root sub-level) that fired a shell: the first walker or ship found looking back along the
     * shell's path, other than the one it hit. Warium and Create Big Cannons shells fired by blocks have no owner,
     * so this is how the shooter is found. Null if none.
     */
    @Nullable
    public static UUID shooter(ServerLevel level, Entity shell, SubLevel hit) {
        Vec3 velocity = shell.getDeltaMovement();
        if (velocity.lengthSqr() < 1.0e-6) {
            return null;
        }
        dev.ryanhcode.sable.api.sublevel.SubLevelContainer container =
                dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level);
        if (container == null) {
            return null;
        }
        UUID victim = WariumCompat.root(level, hit).getUniqueId();
        // The hit walker's own legs and turrets are never the shooter.
        Set<UUID> victimParts = new java.util.HashSet<>();
        net.minecraft.core.BlockPos victimCore = dev.letitwalk.walker.WalkerTracker.coreOf(
                WariumCompat.root(level, hit));
        if (victimCore != null && level.getBlockEntity(victimCore) instanceof WalkerCoreBlockEntity vc) {
            victimParts.addAll(WariumCompat.wholeWalker(level, vc));
        }
        Vec3 from = shell.position();
        Vec3 back = from.subtract(velocity.normalize().scale(PURSUE_RANGE));
        UUID best = null;
        double bestDist = Double.MAX_VALUE;
        for (SubLevel sub : List.copyOf(container.getAllSubLevels())) {
            if (sub.isRemoved()) {
                continue;
            }
            var bb = sub.boundingBox();
            // Shells drop as they fly, so the line back is only roughly where they came from: allow some slack.
            AABB box = new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ()).inflate(4);
            Optional<Vec3> at = box.contains(from) ? Optional.of(from) : box.clip(from, back);
            if (at.isEmpty()) {
                continue;
            }
            SubLevel rootSub = WariumCompat.root(level, sub);
            UUID root = rootSub.getUniqueId();
            if (victimParts.contains(sub.getUniqueId()) || dev.letitwalk.walker.WalkerTracker.coreOf(rootSub) == null) {
                continue;   // one of the hit walker's own parts, or not a walker body (a leg segment, debris...)
            }
            double d = at.get().distanceTo(from);
            if (!root.equals(victim) && d < bestDist) {
                bestDist = d;
                best = root;
            }
        }
        return best;
    }

    /**
     * Where a walker in a fight should walk: towards its foe (the walker that shot it, or for an owned walker the
     * one it is engaged with) while that is farther than its guns reach well. Null when it has no foe, or is close
     * enough to stand and shoot.
     */
    @Nullable
    public static Vec3 pursuit(ServerLevel level, SubLevel any) {
        SubLevel root = WariumCompat.root(level, any);
        long now = level.getGameTime();
        Foe foe = PROVOKED.get(root.getUniqueId());
        if (foe == null || now - foe.time() > PROVOKE_TTL) {
            foe = ENGAGED.get(root.getUniqueId());
            if (foe != null && now - foe.time() > ENGAGE_TTL) {
                ENGAGED.remove(root.getUniqueId());
                foe = null;
            }
        }
        if (foe == null) {
            return null;
        }
        Vec3 them = walkerCentre(level, foe.walker());
        Vec3 us = centre(root);
        if (them == null || them.distanceTo(us) > PURSUE_RANGE) {
            return null;
        }
        double reach = 0;
        for (SubLevel part : WariumCompat.parts(level, root)) {
            for (Gun gun : guns(level, part)) {
                reach = Math.max(reach, gun.range());
            }
        }
        if (reach <= 0) {
            reach = dev.letitwalkautopilot.data.WeaponProfiles.range(TIER_SMALL);
        }
        double flat = Math.hypot(them.x - us.x, them.z - us.z);
        return flat > reach * PURSUE_STOP ? them : null;
    }

    /** Whether a walker has a foe it is fighting right now (so a wandering one stands its ground). */
    public static boolean inFight(ServerLevel level, SubLevel any) {
        UUID root = WariumCompat.root(level, any).getUniqueId();
        long now = level.getGameTime();
        Foe p = PROVOKED.get(root);
        Foe e = ENGAGED.get(root);
        return p != null && now - p.time() <= PROVOKE_TTL && walker(level, p.walker()) != null
                || e != null && now - e.time() <= ENGAGE_TTL && walker(level, e.walker()) != null;
    }

    @Nullable
    private static Target targetForOwned(ServerLevel level, SubLevel root, Vec3 centre, double size, long now) {
        Wild bestWild = null;
        double bestDist = dev.letitwalkautopilot.data.WeaponProfiles.maxRange()
                * dev.letitwalkautopilot.data.WeaponProfiles.maxRange();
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
        // The wild mech it was fighting got out of range: keep after it while it is still a wild aggressive mech.
        Foe foe = ENGAGED.get(root.getUniqueId());
        if (foe != null && now - foe.time() <= ENGAGE_TTL && WILD.containsKey(foe.walker())) {
            SubLevel them = walker(level, foe.walker());
            if (them != null && centre(them).distanceTo(centre) <= PURSUE_RANGE) {
                return walkerTarget(centre(them), Math.max(2.0, Steering.size(them)), size, foe.walker());
            }
        }
        double r = dev.letitwalkautopilot.data.WeaponProfiles.range(TIER_SMALL);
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
        return point.distanceTo(from) <= dev.letitwalkautopilot.data.WeaponProfiles.range(TIER_SMALL) + 8 ? new Target(point, TIER_SMALL, null, entity)
                : new Target(point, 0, null, entity);   // out of small-gun range: aim, but nothing may fire yet
    }

    private static Target walkerTarget(Vec3 point, double theirSize, double ourSize, UUID walker) {
        int tier = theirSize < ourSize * SMALLER ? TIER_MEDIUM : TIER_LARGE;
        return new Target(point, tier, walker, null);
    }

    private static Vec3 centre(SubLevel sub) {
        var bb = sub.boundingBox();   // already in world space
        return new Vec3((bb.minX() + bb.maxX()) / 2, (bb.minY() + bb.maxY()) / 2, (bb.minZ() + bb.maxZ()) / 2);
    }

    // ---------------------------------------------------------------- aim and fire

    private static void aimAndFire(ServerLevel level, SubLevel body, SubLevel part, Pose3dc pose, Gun gun,
                                   Target target, Set<UUID> own, long now) {
        Vec3 from = pose.transformPosition(Vec3.atCenterOf(gun.pos()));
        if (target.point().distanceTo(from) > gun.range()) {
            return;
        }
        if (aimAt(level, pose, gun.pos(), target.point()) && ready(gun, now) && clearShot(level, body, part, pose, gun, target, own)) {
            fire(level, gun, now);
        }
    }

    /** The walker's own structures (body and turrets), which its shots fly past. */
    static Set<UUID> own(List<SubLevel> parts) {
        Set<UUID> own = new HashSet<>();
        for (SubLevel p : parts) {
            own.add(p.getUniqueId());
        }
        return own;
    }

    /** Like {@link #aim}, aiming high enough that the shell falls onto {@code target} (as the landing dots fly). */
    static boolean aimAt(ServerLevel level, Pose3dc pose, BlockPos pos, Vec3 target) {
        return aim(level, pose, pos, lift(level, pose, pos, target));
    }

    /**
     * Whether a gun, as it is aimed now, would hit the target: within the limits of the swivels turning it, and with
     * its shell's path (falling like the landing dots) reaching the target before the ground or anything else.
     */
    static boolean clearShot(ServerLevel level, SubLevel body, SubLevel part, Pose3dc pose, Gun gun, Target target,
                             Set<UUID> own) {
        Vec3 centre = pose.transformPosition(Vec3.atCenterOf(gun.pos()));
        if (!TurretAim.withinLimits(level, body, part, centre, target.point())) {
            return false;
        }
        Vec3 local = TurretAim.wariumAim(level, gun.pos());
        if (local == null) {
            return false;
        }
        Vec3 from = pose.transformPosition(TurretAim.clearOf(level, gun.pos(), local));
        Vec3 dir = pose.transformNormal(local).normalize();
        return hits(level, from, dir, TurretAim.wariumSpeed(level, gun.pos()), gun.range() + 32, own, target);
    }

    /** Follows a shell (each tick: move, lose 1% of its speed, fall 0.05; no known speed: a straight line). */
    static boolean hits(ServerLevel level, Vec3 from, Vec3 dir, float speed, double maxDistance,
                                Set<UUID> own, Target target) {
        boolean straight = speed <= 0f;
        Vec3 pos = from;
        Vec3 vel = dir.scale(straight ? 4.0 : speed);
        double travelled = 0;
        int minY = level.getMinBuildHeight() - 16;
        AABB box = target.entity() == null ? null : target.entity().getBoundingBox().inflate(0.3);
        for (int tick = 0; tick < SHOT_TICKS; tick++) {
            Vec3 next = pos.add(vel);
            SightRay.Hit hit = SightRay.hit(level, pos, next, null, own, SubLevel::logicalPose);
            double blocked = hit == null ? Double.MAX_VALUE : hit.world().distanceToSqr(pos);
            if (box != null) {
                Optional<Vec3> at = box.clip(pos, next);
                if (at.isPresent() && at.get().distanceToSqr(pos) <= blocked) {
                    return true;
                }
            }
            if (hit != null) {
                return target.walker() != null && hit.sub() != null
                        && WariumCompat.vehicle(level, hit.sub()).getUniqueId().equals(target.walker());
            }
            travelled += vel.length();
            pos = next;
            if (travelled > maxDistance || pos.y < minY) {
                return false;
            }
            if (!straight) {
                vel = vel.scale(0.99).add(0, -0.05, 0);
            }
        }
        return false;
    }

    /**
     * The spot to aim at so a shell from the gun at {@code pos} comes down on {@code target}: raised by the drop over
     * that distance (worked out a few times over, as raising the aim changes the drop). The target itself for guns
     * with no known shell speed, and no higher than a 45 degree shot.
     */
    private static Vec3 lift(ServerLevel level, Pose3dc pose, BlockPos pos, Vec3 target) {
        float speed = TurretAim.wariumSpeed(level, pos);
        if (speed <= 0f) {
            return target;
        }
        Vec3 from = pose.transformPosition(Vec3.atCenterOf(pos));
        double reach = Math.hypot(target.x - from.x, target.z - from.z);
        if (reach < 1) {
            return target;
        }
        Vec3 aim = target;
        for (int i = 0; i < 6; i++) {
            double y = heightAt(from, aim.subtract(from).normalize(), speed, reach);
            if (Double.isNaN(y)) {
                break;
            }
            double miss = target.y - y;
            if (Math.abs(miss) < 0.05) {
                break;
            }
            aim = new Vec3(aim.x, Math.min(aim.y + miss, from.y + reach), aim.z);
        }
        return aim;
    }

    /** The height of a shell when it has gone {@code reach} blocks sideways, or NaN if it never gets that far. */
    private static double heightAt(Vec3 from, Vec3 dir, double speed, double reach) {
        Vec3 pos = from;
        Vec3 vel = dir.scale(speed);
        for (int tick = 0; tick < SHOT_TICKS; tick++) {
            Vec3 next = pos.add(vel);
            double before = Math.hypot(pos.x - from.x, pos.z - from.z);
            double after = Math.hypot(next.x - from.x, next.z - from.z);
            if (after >= reach) {
                double t = (reach - before) / Math.max(1.0e-6, after - before);
                return pos.y + (next.y - pos.y) * t;
            }
            pos = next;
            vel = vel.scale(0.99).add(0, -0.05, 0);
        }
        return Double.NaN;
    }

    /**
     * Turns a Warium gun's own aim (X / Z / Pitch) towards {@code target}, as far as its cone allows. True when it
     * then points at the target, or when it only shoots straight ({@link #straightOnly}).
     */
    static boolean aim(ServerLevel level, Pose3dc pose, BlockPos pos, Vec3 target) {
        BlockState state = level.getBlockState(pos);
        Direction facing = facing(state);
        BlockEntity be = level.getBlockEntity(pos);
        if (facing == null || be == null) {
            return false;
        }
        if (straightOnly(level, pos)) {
            straighten(level, pos);
            return true;   // nothing to aim: whether its shell gets there is up to clearShot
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

    /**
     * Whether a gun only shoots straight along its barrel, whatever its own aim (X / Z / Pitch) says: Warium's
     * artillery on any structure, and every cannon on an Artillery swivel. The swivels and the vehicle aim those.
     */
    public static boolean straightOnly(ServerLevel level, BlockPos pos) {
        SubLevel part = Sable.HELPER.getContaining(level, pos);
        if (part == null) {
            return false;   // standing in the world: Warium's own way
        }
        BlockState state = level.getBlockState(pos);
        if (BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals("artillerybreech")) {
            return true;
        }
        return !state.is(WariumCompat.MISSILE) && !state.is(WariumCompat.HARDPOINT)
                && GunSwivelBlockEntity.typeOf(part.getUniqueId()) == GunType.ARTILLERY;
    }

    /** Sets a Warium gun's own aim back to straight along its barrel. */
    public static void straighten(ServerLevel level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) {
            return;
        }
        CompoundTag data = be.getPersistentData();
        if (data.getDouble("X") != 0 || data.getDouble("Z") != 0 || data.getDouble("Pitch") != 0) {
            data.putDouble("X", 0);
            data.putDouble("Z", 0);
            data.putDouble("Pitch", 0);
            be.setChanged();
        }
    }

    /** Whether a gun's pulse gap has passed (always, for guns that fire while held). */
    static boolean ready(Gun gun, long now) {
        Long last = gun.pulse() ? PULSED.get(gun.pos()) : null;
        return last == null || now - last >= gun.pulseGap() || now < last;
    }

    /** Whether a shot from a gun fired every tick is worth checking now: held guns keep firing a few ticks anyway. */
    static boolean due(Gun gun, long now) {
        return ready(gun, now) && (gun.pulse() || gun.hold() < SHOT_CHECK
                || Math.floorMod(now + gun.pos().hashCode(), SHOT_CHECK) == 0);
    }

    private static final int SHOT_CHECK = 4;

    /** Fires a gun: a pulse for cannons and rocket pods (at most every pulse gap), a held signal for the rest. */
    static void fire(ServerLevel level, Gun gun, long now) {
        if (gun.pulse()) {
            if (!ready(gun, now)) {
                return;
            }
            if (PULSED.size() > 4096) {
                PULSED.clear();
            }
            PULSED.put(gun.pos(), now);
            GunTrigger.hold(level, gun.pos(), now);
            level.neighborChanged(gun.pos(), level.getBlockState(gun.pos()).getBlock(), gun.pos());
            GunTrigger.release(level, gun.pos());
        } else {
            GunTrigger.hold(level, gun.pos(), now + gun.hold());
        }
    }

    /** The guns (blocks with a weapon profile) on a structure, by size, looked for again every few seconds. */
    static List<Gun> guns(ServerLevel level, SubLevel part) {
        long now = level.getGameTime();
        Scan scan = GUNS.get(part.getUniqueId());
        if (scan != null && now - scan.time() < SCAN_INTERVAL && now >= scan.time()) {
            return scan.guns();
        }
        List<Gun> found = new ArrayList<>();
        if (dev.letitwalkautopilot.data.WeaponProfiles.any()) {
            dev.letitwalkautopilot.util.PlotScan.matching(part,
                    state -> dev.letitwalkautopilot.data.WeaponProfiles.of(state) != null, (p, state) -> {
                        var profile = dev.letitwalkautopilot.data.WeaponProfiles.of(state);
                        found.add(new Gun(p.immutable(), profile.tier(), profile.pulseBlocks().test(state), profile.range(),
                                profile.pulseGap(), profile.hold()));
                    });
        }
        if (GUNS.size() > 2048) {
            GUNS.clear();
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
