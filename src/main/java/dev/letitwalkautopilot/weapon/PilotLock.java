package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.util.PlotScan;
import dev.letitwalkautopilot.util.SightRay;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A pilot's target lock (also a controller user's: right click while using a controller with gun swivels, keyed by
 * the user's own id; see SwivelControl). With the autopilot in Weapons Control and a weapon kind selected, left click locks onto the structure or
 * entity under the pilot's look (clicking the ground or the sky lets go). The walker's swivels turn to it, the
 * selected kind fires at it on its own, and WariumCE radar and strike spear missiles, IR missiles and seeker spears
 * launched from the walker (or from a vehicle whose swivels the user aims) fly to it. The lock goes when its target does, when it gets too far, or when nobody has piloted the walker for a while.
 */
@EventBusSubscriber(modid = "letitwalk_autopilot")
public final class PilotLock {
    private static final double REACH = 512;
    private static final long PILOT_GRACE = 40;
    private static final int OVERRIDE_CHECK = 20;

    /** A lock on an entity ({@code entity}) or on a spot of a structure ({@code sub}, {@code local}). */
    private static final class Lock {
        final ServerLevel level;
        @Nullable final UUID entity;
        @Nullable final UUID sub;
        final Vec3 local;
        UUID pilot;
        long pilotSeen;
        @Nullable Vec3 point;
        Vec3 velocity = Vec3.ZERO;

        Lock(ServerLevel level, @Nullable UUID entity, @Nullable UUID sub, Vec3 local, UUID pilot, long now) {
            this.level = level;
            this.entity = entity;
            this.sub = sub;
            this.local = local;
            this.pilot = pilot;
            this.pilotSeen = now;
        }
    }

    /** Locks by the walker's root structure. */
    private static final Map<UUID, Lock> LOCKS = new HashMap<>();
    private record Override(boolean on, long time) {
    }

    private static final Map<WalkerCoreBlockEntity, Override> OVERRIDES = new java.util.WeakHashMap<>();

    private PilotLock() {
    }

    /** Whether the walker's autopilot is in Weapons Control (checked again every second). */
    static boolean weaponsControl(ServerLevel level, WalkerCoreBlockEntity core) {
        long now = level.getGameTime();
        Override o = OVERRIDES.get(core);
        if (o != null && now - o.time() < OVERRIDE_CHECK && now >= o.time()) {
            return o.on();
        }
        boolean on = false;
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (body != null) {
            for (SubLevel part : WariumCompat.parts(level, WariumCompat.root(level, body))) {
                if (PlotScan.find(part, AutopilotBlockEntity.class, AutopilotBlockEntity::weaponsControl) != null) {
                    on = true;
                    break;
                }
            }
        }
        OVERRIDES.put(core, new Override(on, now));
        return on;
    }

    @Nullable
    private static UUID rootOf(ServerLevel level, WalkerCoreBlockEntity core) {
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        return body == null ? null : WariumCompat.root(level, body).getUniqueId();
    }

    private static boolean ssrdLooked;
    @Nullable
    private static java.lang.reflect.Field ssrdRange;

    /**
     * How far structures can be locked, in blocks: the usual reach, or with Separate Sable Render Distance (which
     * sends structures to players far past the view distance, drawn over Distant Horizons' terrain) as far as it
     * sends them.
     */
    static double reach() {
        if (!ssrdLooked) {
            ssrdLooked = true;
            if (net.neoforged.fml.ModList.get().isLoaded("ssrd")) {
                try {
                    ssrdRange = Class.forName("net.ranold.ssrd.Config").getField("physicsTrackingRange");
                } catch (ReflectiveOperationException | RuntimeException e) {
                    dev.letitwalkautopilot.LetItWalkAutopilot.LOGGER.warn("Separate Sable Render Distance found, but not its range: far locks keep the usual reach");
                }
            }
        }
        if (ssrdRange != null) {
            try {
                double range = ssrdRange.getDouble(null);
                if (Double.isFinite(range)) {
                    return Math.max(REACH, Math.min(range, 16384));
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                ssrdRange = null;
            }
        }
        return REACH;
    }

    /** The locked point for the walker whose root structure is {@code root}, or null. */
    @Nullable
    static Vec3 point(UUID root) {
        Lock lock = LOCKS.get(root);
        return lock == null ? null : lock.point;
    }

    /** The locked target, for checking that a shot would hit it, or null. */
    @Nullable
    static WalkerGuns.Target target(UUID root) {
        Lock lock = LOCKS.get(root);
        if (lock == null || lock.point == null) {
            return null;
        }
        Entity entity = lock.entity == null ? null : lock.level.getEntity(lock.entity);
        UUID walker = null;
        if (lock.sub != null) {
            SubLevelContainer container = SubLevelContainer.getContainer(lock.level);
            SubLevel sub = container == null ? null : container.getSubLevel(lock.sub);
            if (sub != null) {
                walker = WariumCompat.vehicle(lock.level, sub).getUniqueId();
            }
        }
        return new WalkerGuns.Target(lock.point, 3, walker, entity);
    }

    /** The locked target's velocity, in blocks per tick (zero when unknown). */
    static Vec3 velocity(UUID root) {
        Lock lock = LOCKS.get(root);
        return lock == null ? Vec3.ZERO : lock.velocity;
    }

    static void forgetAll() {
        LOCKS.clear();
        OVERRIDES.clear();
    }

    /** The pilot clicked: lock onto what they look at, or let go if that is nothing they can lock. */
    static void click(ServerLevel level, ServerPlayer pilot, WalkerCoreBlockEntity core) {
        UUID root = rootOf(level, core);
        if (root == null) {
            return;
        }
        clickFor(level, pilot, root, new HashSet<>(WariumCompat.wholeWalker(level, core)));
    }

    /**
     * Locks onto what {@code pilot} looks at, for {@code key}: a walker's root structure, or a controller user's own
     * id (see SwivelControl). {@code own} are the structures that are theirs: never locked, and seen through.
     */
    static void clickFor(ServerLevel level, ServerPlayer pilot, UUID key, Set<UUID> own) {
        UUID root = key;
        Vec3 eye = pilot.getEyePosition();
        SubLevel seat = Sable.HELPER.getContaining(level, eye);
        if (seat != null) {
            eye = seat.logicalPose().transformPosition(eye);
        }
        Vec3 dir = pilot.getViewVector(1f);   // already turned with the seat (like the main sight's)
        // Toward the spot under the sight (sent by the client: in third person the camera is not at the eyes).
        Vec3 aimed = AimPoints.of(pilot);
        if (aimed != null && aimed.distanceToSqr(eye) > 1.0e-4) {
            dir = aimed.subtract(eye).normalize();
        }
        double far = reach();
        Vec3 end = eye.add(dir.scale(far));
        SightRay.Hit block = SightRay.hit(level, eye, end, pilot, own, SubLevel::logicalPose);
        if (block != null && block.sub() == null && block.world().distanceTo(eye) > REACH) {
            block = null;   // past the usual reach only structures lock, not the ground
        }
        // Creatures lock within the usual reach; structures as far as they are sent to players.
        double reach = Math.min(REACH, block == null ? far : block.world().distanceTo(eye));
        Vec3 stop = eye.add(dir.scale(reach));
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(level, pilot, eye, stop,
                new AABB(eye, stop).inflate(1.0), e -> e.isAlive() && e.isPickable() && !e.isSpectator()
                        && e != pilot && !pilot.isPassengerOfSameVehicle(e) && !onWalker(level, e, own), 0.3f);
        Lock lock = null;
        long now = level.getGameTime();
        if (entityHit != null) {
            // Big multi-part mobs (the ender dragon) are hit by one of their parts: lock the whole mob.
            Entity hitEntity = entityHit.getEntity();
            if (hitEntity instanceof net.neoforged.neoforge.entity.PartEntity<?> part && part.getParent() != null) {
                hitEntity = part.getParent();
            }
            lock = new Lock(level, hitEntity.getUUID(), null, Vec3.ZERO, pilot.getUUID(), now);
        } else if (block != null && block.sub() != null && !own.contains(block.sub().getUniqueId())) {
            UUID hitRoot = WariumCompat.vehicle(level, block.sub()).getUniqueId();
            if (!hitRoot.equals(root) && !own.contains(hitRoot)) {
                lock = new Lock(level, null, block.sub().getUniqueId(), block.local(), pilot.getUUID(), now);
            }
        }
        if (lock == null) {
            if (LOCKS.remove(root) != null) {
                send(pilot, null);
            }
            return;
        }
        if (friendly(level, pilot, lock)) {
            // Never aim at friends: the pilot's own walkers, or (with Open Parties and Claims) party members and
            // allies and their walkers.
            pilot.displayClientMessage(net.minecraft.network.chat.Component.literal("Friendly: not locked"), true);
            if (LOCKS.remove(root) != null) {
                send(pilot, null);
            }
            return;
        }
        lock.point = resolve(lock);
        LOCKS.put(root, lock);
        send(pilot, lock);
    }

    /** Whether a new lock is on a friend of the pilot, or a friend's walker. */
    private static boolean friendly(ServerLevel level, ServerPlayer pilot, Lock lock) {
        var server = level.getServer();
        if (lock.entity != null) {
            Entity e = level.getEntity(lock.entity);
            return e instanceof net.minecraft.world.entity.player.Player p
                    && dev.letitwalkautopilot.compat.WalkerOwners.friends(server, pilot.getUUID(), p.getUUID());
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        SubLevel sub = container == null || lock.sub == null ? null : container.getSubLevel(lock.sub);
        return sub != null && dev.letitwalkautopilot.compat.WalkerOwners.friends(server, pilot.getUUID(),
                dev.letitwalkautopilot.compat.WalkerOwners.ownerOf(level, sub));
    }

    /** Whether an entity is on (or riding something on) one of the walker's own structures: never a target. */
    private static boolean onWalker(ServerLevel level, Entity e, Set<UUID> own) {
        Entity base = e.getRootVehicle();
        for (Entity x : new Entity[]{e, base}) {
            SubLevel in = Sable.HELPER.getContaining(level, x.position());
            if (in != null && own.contains(in.getUniqueId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Where a spear missile fired from {@code hardpoint} should fly: the walker's lock, else what its autopilot is
     * shooting at. {point, velocity per tick}, or null when it has nothing to fly to.
     */
    @Nullable
    public static Vec3[] guidance(ServerLevel level, net.minecraft.core.BlockPos hardpoint) {
        SubLevel sub = Sable.HELPER.getContaining(level, hardpoint);
        if (sub == null) {
            return null;
        }
        return guidanceFor(level, WariumCompat.vehicle(level, sub));
    }

    /**
     * Where a missile launched from the vehicle whose root structure is {@code root} should fly: its pilot's lock,
     * else the lock of whoever aims a gun swivel on it from a controller, else what its autopilot is shooting at.
     * {point, velocity per tick}, or null when it has nothing to fly to.
     */
    @Nullable
    public static Vec3[] guidanceFor(ServerLevel level, SubLevel root) {
        Vec3 point = point(root.getUniqueId());
        if (point != null) {
            return new Vec3[]{point, velocity(root.getUniqueId())};
        }
        UUID user = SwivelControl.lockedUserOn(level, root);
        if (user != null) {
            Vec3 at = point(user);
            if (at != null) {
                return new Vec3[]{at, velocity(user)};
            }
        }
        Vec3 auto = WalkerGuns.target(level, root);
        return auto == null ? null : new Vec3[]{auto, Vec3.ZERO};
    }

    /** A lock somebody holds: its key (a walker's root structure or a controller user's id), who, and on what. */
    record Held(UUID key, UUID pilot, @Nullable UUID sub, @Nullable Entity entity) {
    }

    /** Every lock held in {@code level} (for the warnings its targets get, see MissileWarnings). */
    static java.util.List<Held> held(ServerLevel level) {
        java.util.List<Held> out = new java.util.ArrayList<>();
        LOCKS.forEach((key, lock) -> {
            if (lock.level == level && lock.point != null) {
                out.add(new Held(key, lock.pilot, lock.sub, lock.entity == null ? null : level.getEntity(lock.entity)));
            }
        });
        return out;
    }

    /** Lets go of the walker's lock, if it has one. */
    static void drop(ServerLevel level, WalkerCoreBlockEntity core, ServerPlayer pilot) {
        UUID root = rootOf(level, core);
        if (root != null && LOCKS.remove(root) != null) {
            send(pilot, null);
        }
    }

    /** The pilot of a locked walker is still there. */
    static void seen(ServerLevel level, WalkerCoreBlockEntity core, ServerPlayer pilot) {
        UUID root = rootOf(level, core);
        if (root != null) {
            seenFor(level, root, pilot);
        }
    }

    /** Whoever aims at {@code key}'s lock (a walker's pilot, a controller's user) is still there. */
    static void seenFor(ServerLevel level, UUID key, ServerPlayer pilot) {
        Lock lock = LOCKS.get(key);
        if (lock != null) {
            if (!lock.pilot.equals(pilot.getUUID())) {
                lock.pilot = pilot.getUUID();
                send(pilot, lock);
            }
            lock.pilotSeen = level.getGameTime();
        }
    }

    @Nullable
    private static Vec3 resolve(Lock lock) {
        if (lock.entity != null) {
            Entity e = lock.level.getEntity(lock.entity);
            return e == null || !e.isAlive() ? null : e.getBoundingBox().getCenter();
        }
        SubLevelContainer container = SubLevelContainer.getContainer(lock.level);
        SubLevel sub = container == null || lock.sub == null ? null : container.getSubLevel(lock.sub);
        return sub == null || sub.isRemoved() ? null : sub.logicalPose().transformPosition(lock.local);
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        for (Iterator<Map.Entry<UUID, Lock>> it = LOCKS.entrySet().iterator(); it.hasNext(); ) {
            Lock lock = it.next().getValue();
            long now = lock.level.getGameTime();
            Vec3 before = lock.point;
            lock.point = resolve(lock);
            ServerPlayer pilot = lock.level.getServer().getPlayerList().getPlayer(lock.pilot);
            boolean far = lock.point != null && pilot != null
                    && lock.point.distanceTo(pilot.position()) > (lock.entity != null ? REACH : reach()) * 1.5;
            if (lock.point == null || far || now - lock.pilotSeen > PILOT_GRACE) {
                it.remove();
                if (pilot != null) {
                    send(pilot, null);
                }
                continue;
            }
            lock.velocity = before == null ? Vec3.ZERO : lock.point.subtract(before);
        }
    }

    private static void send(ServerPlayer pilot, @Nullable Lock lock) {
        AutopilotNetwork.LockPayload payload = lock == null ? AutopilotNetwork.LockPayload.NONE
                : lock.entity != null
                        ? new AutopilotNetwork.LockPayload(1, entityId(lock), new UUID(0, 0), Vec3.ZERO)
                        : new AutopilotNetwork.LockPayload(2, 0, lock.sub, lock.local);
        PacketDistributor.sendToPlayer(pilot, payload);
    }

    private static int entityId(Lock lock) {
        Entity e = lock.level.getEntity(lock.entity);
        return e == null ? -1 : e.getId();
    }
}
