package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Steers WariumCE's IR missiles and seeker spears launched from a walker or a vehicle with gun swivels to that
 * vehicle's target lock (see {@link PilotLock#guidanceFor}), leading a moving target. When a missile appears, the
 * vehicle it came out of is noted on it; each flight tick, after WariumCE's own steering, its flight is turned toward
 * the lock. Missiles from anywhere else, or from a vehicle with nothing to aim at, fly as WariumCE makes them.
 * Players are sent the missiles to mark on their screen: their own, and those flying at them or their vehicle.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class MissileGuidance {
    /** Missiles marked on the sights (and noted with the vehicle they came out of): the guided ones and the spears. */
    private static final Set<ResourceLocation> TRACKED = Set.of(
            ResourceLocation.fromNamespaceAndPath("wariumce", "ir_missile"),
            ResourceLocation.fromNamespaceAndPath("wariumce", "seeker_spear_missile_projectile"),
            ResourceLocation.fromNamespaceAndPath("wariumce", "radar_spear_missile_projectile"),
            ResourceLocation.fromNamespaceAndPath("wariumce", "strike_spear_projectile"),
            ResourceLocation.fromNamespaceAndPath("wariumce", "fire_spear_rocket_projectile"),
            ResourceLocation.fromNamespaceAndPath("wariumce", "large_radar_missile_projectile"),
            ResourceLocation.fromNamespaceAndPath("wariumce", "large_rocket"));
    /** Tracked missiles in flight that came out of a vehicle. */
    private static final List<Entity> LIVE = new java.util.ArrayList<>();
    /** Players sent marks last time (they get one empty list when theirs run out). */
    private static final Set<UUID> MARKED = new java.util.HashSet<>();
    /** How often (ticks) the marks are sent. */
    private static final int MARK_INTERVAL = 2;
    /** A missile flying to within this many blocks of a player (or of their vehicle) is coming for them. */
    private static final double INCOMING_REACH = 6;
    /** Where the vehicle a missile came out of is kept, in the missile's own data. */
    private static final String FROM = "letitwalk_autopilot:launched_from";
    /** A missile this close (blocks) to a structure's bounds when it appears came out of it. */
    private static final double LAUNCH_REACH = 4;
    /** Ticks of straight flight first, to clear the launcher. */
    private static final int CLEAR_TICKS = 3;
    /** How far the missile may turn in one tick, in radians (about 9 degrees). */
    private static final double MAX_TURN = Math.toRadians(9);

    private MissileGuidance() {
    }

    static void forgetAll() {
        LIVE.clear();
        MARKED.clear();
    }

    /** The root structure of the vehicle a missile came out of, or null. */
    @Nullable
    static UUID launchedFrom(Entity missile) {
        CompoundTag data = missile.getPersistentData();
        return data.hasUUID(FROM) ? data.getUUID(FROM) : null;
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        Entity e = event.getEntity();
        if (!(event.getLevel() instanceof ServerLevel level)
                || !TRACKED.contains(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()))) {
            return;
        }
        if (!event.loadedFromDisk()) {
            SubLevel from = launcher(level, e.position());
            if (from != null) {
                e.getPersistentData().putUUID(FROM, WariumCompat.vehicle(level, from).getUniqueId());
            }
        }
        if (e.getPersistentData().hasUUID(FROM) && LIVE.size() < 1024) {
            LIVE.add(e);
        }
    }

    /**
     * A missile never goes off on the vehicle it came out of (its blocks, its turrets, or anyone aboard): it flies on
     * through. It still explodes on anything else, and when its time runs out.
     */
    @SubscribeEvent
    public static void onImpact(net.neoforged.neoforge.event.entity.ProjectileImpactEvent event) {
        Entity missile = event.getEntity();
        if (!(missile.level() instanceof ServerLevel level) || !missile.getPersistentData().hasUUID(FROM)) {
            return;
        }
        UUID from = missile.getPersistentData().getUUID(FROM);
        net.minecraft.world.phys.HitResult hit = event.getRayTraceResult();
        SubLevel struck = null;
        if (hit instanceof net.minecraft.world.phys.BlockHitResult block) {
            struck = dev.ryanhcode.sable.Sable.HELPER.getContaining(level, block.getBlockPos());
            if (struck == null) {
                struck = dev.ryanhcode.sable.Sable.HELPER.getContaining(level, block.getLocation());
            }
        } else if (hit instanceof net.minecraft.world.phys.EntityHitResult entityHit) {
            Entity target = entityHit.getEntity().getRootVehicle();
            struck = dev.ryanhcode.sable.Sable.HELPER.getVehicleSubLevel(entityHit.getEntity());
            if (struck == null) {
                struck = dev.ryanhcode.sable.Sable.HELPER.getContaining(target);
            }
        }
        if (struck != null && WariumCompat.vehicle(level, struck).getUniqueId().equals(from)) {
            event.setCanceled(true);
        }
    }

    /** Sends each player the missiles to mark: theirs (out of a vehicle they pilot or aim from) and incoming. */
    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % MARK_INTERVAL != 0) {
            return;
        }
        LIVE.removeIf(Entity::isRemoved);
        java.util.Map<ServerLevel, List<Entity>> byLevel = new java.util.HashMap<>();
        for (Entity e : LIVE) {
            if (e.level() instanceof ServerLevel level) {
                byLevel.computeIfAbsent(level, k -> new java.util.ArrayList<>()).add(e);
            }
        }
        Set<UUID> marked = new java.util.HashSet<>();
        for (ServerLevel level : event.getServer().getAllLevels()) {
            List<Entity> missiles = byLevel.getOrDefault(level, List.of());
            List<net.minecraft.server.level.ServerPlayer> players = level.players();
            if (players.isEmpty()) {
                continue;
            }
            // Each missile's vehicle and where it flies, once for all players.
            SubLevelContainer container = SubLevelContainer.getContainer(level);
            java.util.Map<UUID, Vec3> aimed = new java.util.HashMap<>();
            for (Entity m : missiles) {
                UUID root = m.getPersistentData().getUUID(FROM);
                if (!aimed.containsKey(root)) {
                    SubLevel sub = container == null ? null : container.getSubLevel(root);
                    Vec3[] guide = sub == null || sub.isRemoved() ? null : PilotLock.guidanceFor(level, sub);
                    aimed.put(root, guide == null ? null : guide[0]);
                }
            }
            for (net.minecraft.server.level.ServerPlayer player : players) {
                List<dev.letitwalkautopilot.network.AutopilotNetwork.MissileMark> marks = new java.util.ArrayList<>();
                if (!missiles.isEmpty()) {
                    Set<UUID> mine = SwivelControl.rootsAimedBy(level, player);
                    SubLevel seat = dev.ryanhcode.sable.Sable.HELPER.getVehicleSubLevel(player);
                    if (seat == null) {
                        seat = dev.ryanhcode.sable.Sable.HELPER.getContaining(player);
                    }
                    AABB vehicle = null;
                    if (seat != null) {
                        SubLevel root = WariumCompat.vehicle(level, seat);
                        mine.add(root.getUniqueId());
                        for (SubLevel part : WariumCompat.parts(level, root)) {
                            var bb = part.boundingBox();
                            AABB box = new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ());
                            vehicle = vehicle == null ? box : vehicle.minmax(box);
                        }
                    }
                    AABB near = (vehicle == null ? player.getBoundingBox() : vehicle).inflate(INCOMING_REACH);
                    for (Entity m : missiles) {
                        if (marks.size() >= dev.letitwalkautopilot.network.AutopilotNetwork.MAX_MISSILES) {
                            break;
                        }
                        UUID root = m.getPersistentData().getUUID(FROM);
                        if (mine.contains(root)) {
                            marks.add(new dev.letitwalkautopilot.network.AutopilotNetwork.MissileMark(m.getId(), m.position(), false));
                        } else if (aimed.get(root) instanceof Vec3 at && near.contains(at)) {
                            marks.add(new dev.letitwalkautopilot.network.AutopilotNetwork.MissileMark(m.getId(), m.position(), true));
                        }
                    }
                }
                if (!marks.isEmpty() || MARKED.contains(player.getUUID())) {
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                            new dev.letitwalkautopilot.network.AutopilotNetwork.MissilesPayload(marks));
                }
                if (!marks.isEmpty()) {
                    marked.add(player.getUUID());
                }
            }
        }
        MARKED.clear();
        MARKED.addAll(marked);
    }

    /** The structure whose bounds are nearest {@code at}, within {@link #LAUNCH_REACH}; null if none. */
    @Nullable
    private static SubLevel launcher(ServerLevel level, Vec3 at) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return null;
        }
        SubLevel best = null;
        double bestSq = Double.MAX_VALUE;
        for (SubLevel sub : List.copyOf(container.getAllSubLevels())) {
            if (sub.isRemoved()) {
                continue;
            }
            var bb = sub.boundingBox();   // world space
            AABB box = new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ()).inflate(LAUNCH_REACH);
            if (!box.contains(at)) {
                continue;
            }
            // Inside one beats beside another; among those as near, the one whose middle is nearest.
            AABB tight = box.deflate(LAUNCH_REACH);
            double d = tight.distanceToSqr(at) * 1.0e6 + tight.getCenter().distanceToSqr(at);
            if (d < bestSq) {
                bestSq = d;
                best = sub;
            }
        }
        return best;
    }

    /** Called each flight tick of a guided missile type, after WariumCE's own steering (server side only). */
    public static void steer(ServerLevel level, Entity missile) {
        CompoundTag data = missile.getPersistentData();
        if (!data.hasUUID(FROM) || missile.tickCount < CLEAR_TICKS) {
            return;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        UUID id = data.getUUID(FROM);
        SubLevel root = container == null ? null : container.getSubLevel(id);
        if (root == null || root.isRemoved()) {
            return;
        }
        Vec3[] guide = PilotLock.guidanceFor(level, root);
        if (guide == null) {
            return;
        }
        Vec3 velocity = missile.getDeltaMovement();
        double speed = velocity.length();
        if (speed < 1.0e-3) {
            return;
        }
        Vec3 pos = missile.position();
        // Lead a moving target: where it will be when the missile gets there (refined twice).
        Vec3 aim = guide[0];
        for (int i = 0; i < 2; i++) {
            double t = aim.distanceTo(pos) / speed;
            aim = guide[0].add(guide[1].scale(t));
        }
        Vec3 want = aim.subtract(pos);
        if (want.lengthSqr() < 1.0e-6) {
            return;
        }
        Vec3 dir = turn(velocity.scale(1 / speed), want.normalize(), MAX_TURN);
        missile.setDeltaMovement(dir.scale(speed));
        missile.hurtMarked = true;   // send the new flight to players now
    }

    /** {@code from} turned toward {@code to} (both unit length) by at most {@code max} radians. */
    private static Vec3 turn(Vec3 from, Vec3 to, double max) {
        double cos = Math.max(-1, Math.min(1, from.dot(to)));
        double angle = Math.acos(cos);
        if (angle <= max) {
            return to;
        }
        Vec3 side = to.subtract(from.scale(cos));
        if (side.lengthSqr() < 1.0e-9) {
            // Straight behind: turn about any axis across the flight.
            side = Math.abs(from.y) < 0.9 ? from.cross(new Vec3(0, 1, 0)) : from.cross(new Vec3(1, 0, 0));
        }
        side = side.normalize();
        return from.scale(Math.cos(max)).add(side.scale(Math.sin(max))).normalize();
    }
}
