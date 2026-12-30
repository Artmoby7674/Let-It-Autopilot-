package dev.letitwalkautopilot.client;

import dev.letitwalk.client.PilotInput;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.compat.DistantHorizonsCompat;
import dev.letitwalkautopilot.config.AutopilotClientConfig;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.network.GunSight;
import dev.letitwalkautopilot.util.Ballistics;
import dev.letitwalkautopilot.util.SightMath;
import dev.letitwalkautopilot.util.SightRay;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector2f;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The sights while aiming (piloting a walker, or using a controller with gun swivels bound to it), in first or third
 * person:
 * <ul>
 * <li>"> ° <", always at the centre of the screen: the camera's ray goes from there into the world, and where it hits
 * is sent to the server as the aim point; the guns aim so their shells come down on it.</li>
 * <li>A faded "> ° <" where the guns can actually point, when the aim point is past what the walker's swivels allow.</li>
 * <li>A "." where each gun's shell would land; faded for guns not in the selected weapon group.</li>
 * <li>For Anti-Air guns, and a moving creature or ship near the sight, a "◯" where to aim so the shells meet it, with up to five "⋅"
 * between it and the target (further apart when the circle is far ahead).</li>
 * </ul>
 * Sights see through the aimer's own structures. They reach weapons.sightRange blocks; past the loaded chunks they
 * use Distant Horizons' far terrain when it is installed.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class AimCrosshair {
    /** Fallback reach when the config is not loaded; see {@link #range()}. */
    private static final double DEFAULT_RANGE = 1024;
    /** Far-terrain rays (Distant Horizons) allowed per tick for the landing dots, so many guns stay cheap. */
    private static final int FAR_RAYS_PER_TICK = 256;
    private static int farRays;
    private static final String MARK = "> ° <";
    /** In Weapons Control: the guns do not follow the sight, they shoot at the pilot's lock. */
    private static final String MARK_WEAPONS = ") ° (";
    private static final String DOT = ".";
    private static final String LEAD = "◯";
    private static final String LEAD_DOT = "⋅";
    /** Longest a shell is followed, in ticks (a minute: long artillery shots). */
    private static final int MAX_TICKS = 1200;
    /** The ghost shows when the guns can point no closer than this to the aim (cosine of about 1.5 degrees). */
    private static final double GHOST_COS = Math.cos(Math.toRadians(1.5));
    /** A target gets a lead circle when it or its circle is within this of the sight (cosine of 12 degrees). */
    private static final double LEAD_COS = Math.cos(Math.toRadians(12));
    /** Slower than this (blocks a tick), a target needs no lead. */
    private static final double MIN_TARGET_SPEED = 0.03;
    /** Creatures this far around the camera are looked at for a lead circle. */
    private static final double LEAD_SEARCH = 160;
    private static final float LEAD_DOT_SPACING = 7f;
    private static final int MAX_LEAD_DOTS = 5;

    private record Landing(Vec3 at, boolean bright) {
    }

    private record ScreenDot(Vector2f at, boolean bright) {
    }

    /** Where the first Artillery gun's shell lands (for the Artillery readouts), or null. */
    @Nullable
    private static Vec3 artilleryLanding;

    /** Where the first Artillery gun's shell lands, in the world, or null when it lands nowhere in reach. */
    @Nullable
    public static Vec3 artilleryLanding() {
        return artilleryLanding;
    }

    /** What the Artillery landing readout shows. */
    public enum Prediction {
        /** The cannon is turning or moving: no prediction until it settles. */
        MOVING,
        /** Settled, waiting on far terrain (Distant Horizons) to know where the shell comes down. */
        CALCULATING,
        /** Settled and worked out: {@link #artilleryLanding()}. */
        LANDED
    }

    private static Prediction prediction = Prediction.MOVING;
    /** The cannon must hold still this many ticks before its landing is worked out. */
    private static final int SETTLE_TICKS = 6;
    /** Still means turning less than this a tick (radians, about 0.1 degree) and moving less than this (blocks). */
    private static final double STILL_TURN = Math.toRadians(0.1);
    private static final double STILL_MOVE = 0.1;
    @Nullable
    private static Vec3 lastBarrel;
    @Nullable
    private static Vec3 lastMuzzle;
    private static int stillTicks;

    public static Prediction prediction() {
        return prediction;
    }

    /** Whether {@link #artilleryLanding()} is only the flat-ground estimate (landing at the cannon's height). */
    public static boolean artilleryEstimated() {
        return artilleryEstimated;
    }

    private static boolean artilleryEstimated;
    /**
     * Where the last far flight came back down to its cannon's height past the loaded chunks, or null: the landing
     * when nothing better is known. Shells this fast come down steeply, so ground 100 blocks lower only adds about
     * 10 blocks of range.
     */
    @Nullable
    private static Vec3 farEstimate;

    /** Where each gun's shell lands, in the world (worked out each tick). */
    private static final List<Landing> landings = new ArrayList<>();
    /** The landing spots on screen, from -1 to 1 on both axes (y up). */
    private static final List<ScreenDot> dots = new ArrayList<>();

    /** Where the guns can point when that is not the aim point, in the world (each tick); null when they can. */
    @Nullable
    private static Vec3 ghost;
    /** The lead target: a creature or a ship, and the lead circle's offset from its centre (each tick). */
    @Nullable
    private static Entity leadEntity;
    @Nullable
    private static UUID leadSub;
    private static Vec3 leadOffset = Vec3.ZERO;

    private static boolean visible;
    @Nullable
    private static Vector2f ghostOnScreen;
    @Nullable
    private static Vector2f leadOnScreen;
    @Nullable
    private static Vector2f targetOnScreen;

    private AimCrosshair() {
    }

    /** How far the sights reach (config: weapons.sightRange). */
    private static double range() {
        return AutopilotClientConfig.SPEC.isLoaded() ? AutopilotClientConfig.SIGHT_RANGE.get() : DEFAULT_RANGE;
    }

    /**
     * Where a segment first hits something: loaded blocks and structures, or past the loaded chunks Distant Horizons'
     * far terrain (when installed, and while this tick's budget of far rays lasts).
     */
    @Nullable
    private static Vec3 hit(Minecraft mc, LocalPlayer player, Vec3 from, Vec3 to, Set<UUID> own, @Nullable String far) {
        Vec3 hit = SightRay.clip(mc.level, from, to, player, own, SubLevel::logicalPose);
        if (hit != null || far == null || !DistantHorizonsCompat.present()) {
            return hit;
        }
        if (realChunk(mc, from) && realChunk(mc, to)) {
            return null;   // all in loaded terrain: the blocks there are the truth
        }
        if (farRays-- <= 0) {
            return null;
        }
        Vec3 span = to.subtract(from);
        double length = span.length();
        Vec3 dh = length < 1.0e-6 ? null : DistantHorizonsCompat.raycast(far, from, span.scale(1 / length), length);
        // Only far terrain counts: where blocks are loaded, they already said there is nothing.
        return dh != null && !realChunk(mc, dh) ? dh : null;
    }

    /** Whether a creature sits on the aimer's own structures (seats there have their place inside the structure). */
    private static boolean aboard(Minecraft mc, Entity e, Set<UUID> own) {
        for (Entity x : new Entity[]{e, e.getRootVehicle()}) {
            SubLevel in = dev.ryanhcode.sable.Sable.HELPER.getContaining(mc.level, x.position());
            if (in != null && own.contains(in.getUniqueId())) {
                return true;
            }
        }
        return false;
    }

    private static final Pose3dc WORLD_POSE = new dev.ryanhcode.sable.companion.math.Pose3d();

    /** Piloting a walker, or using a controller with gun swivels bound to it. */
    public static boolean aiming() {
        return PilotInput.isActive() || GunSight.controlling();
    }

    /** Whether the sights are up (so the zoom works and Minecraft's own crosshair is hidden). */
    public static boolean sightsUp() {
        return aiming() && GunSight.current() != null;
    }

    // ---------------------------------------------------------------- each tick: landings, aim point, ghost, lead

    /** The last aim point and look sent while the camera showed where to aim (see {@link AimHold}). */
    @Nullable
    private static Vec3 heldPoint;
    private static Vec3 heldLook;

    /** Ticks seen: the sights' rays and shell flights are worked out every other tick (no visible difference). */
    private static long ticks;

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if ((ticks++ & 1) != 0 && sightsUp()) {
            return;   // keep last tick's landings, aim point, ghost and lead
        }
        landings.clear();
        Vec3 keptLanding = artilleryLanding;
        artilleryLanding = null;
        boolean artilleryDone = false;
        farRays = FAR_RAYS_PER_TICK;
        ghost = null;
        leadEntity = null;
        leadSub = null;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        AutopilotNetwork.GunSightPayload sight = GunSight.current();
        if (player == null || mc.level == null || sight == null || !aiming()) {
            DIM.clear();
            heldPoint = null;   // a new turn at the guns starts from a fresh aim
            return;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(mc.level);
        if (container == null) {
            return;
        }
        Set<UUID> own = own(sight);
        String selected = WeaponSelect.selectedId();
        Vec3 muzzles = Vec3.ZERO;
        double speeds = 0;
        double drags = 0;
        int shooters = 0;
        int gun = 0;
        for (AutopilotNetwork.GunRay ray : sight.guns()) {
            gun++;
            if (container.getSubLevel(ray.part()) instanceof ClientSubLevel part) {
                Pose3dc pose = part.logicalPose();
                Vec3 from = pose.transformPosition(ray.origin());
                boolean bright = sight.remote() && selected.isEmpty() || ray.kind().equals(selected);
                boolean artillery = ray.type() == dev.letitwalkautopilot.weapon.GunType.ARTILLERY.ordinal();
                Vec3 barrelDir = pose.transformNormal(ray.dir()).normalize();
                if (artillery && !artilleryDone && ray.speed() > 0) {
                    artilleryDone = true;
                    // Worked out only once the cannon holds still (every other tick: these ticks are two apart).
                    boolean still = lastBarrel != null && lastMuzzle != null
                            && Math.acos(Math.min(1, lastBarrel.dot(barrelDir))) < STILL_TURN * 2
                            && lastMuzzle.distanceTo(from) < STILL_MOVE * 2;
                    lastBarrel = barrelDir;
                    lastMuzzle = from;
                    stillTicks = still ? stillTicks + 2 : 0;
                    if (stillTicks < SETTLE_TICKS) {
                        prediction = Prediction.MOVING;
                        fly(mc, player, gun, from, barrelDir, ray.speed(), ray.drag(), ray.gravity(), own, bright);
                    } else {
                        int unknownBefore = DistantHorizonsCompat.unknown;
                        Vec3 landed = flyFar(mc, player, gun, from, barrelDir, ray.speed(), ray.drag(), ray.gravity(),
                                own);
                        boolean waiting = DistantHorizonsCompat.unknown != unknownBefore;
                        if (landed != null) {
                            artilleryLanding = landed;
                            artilleryEstimated = false;
                            prediction = Prediction.LANDED;
                        } else if (waiting) {
                            // Still waiting on far terrain: keep a landing already found while settled.
                            artilleryLanding = prediction == Prediction.LANDED ? keptLanding : null;
                            if (artilleryLanding == null) {
                                prediction = Prediction.CALCULATING;
                            }
                        } else if (farEstimate != null) {
                            // No far terrain to go by (no Distant Horizons, or nothing there yet): flat ground.
                            artilleryLanding = farEstimate;
                            artilleryEstimated = true;
                            prediction = Prediction.LANDED;
                        } else {
                            // Every shell lands somewhere: keep working on it (far terrain may still be loading).
                            prediction = Prediction.CALCULATING;
                            long now = System.currentTimeMillis();
                            if (now - farStatusLogged > 10_000) {
                                farStatusLogged = now;
                                LetItWalkAutopilot.LOGGER.info("Artillery landing not found: shell {}; Distant Horizons "
                                                + "{} ({} far answers so far, {} hit terrain); shell speed {}, drag {}, "
                                                + "gravity {}", farStatus, DistantHorizonsCompat.present() ? "on" : "off",
                                        DistantHorizonsCompat.answered, DistantHorizonsCompat.hits, ray.speed(),
                                        ray.drag(), ray.gravity());
                            }
                        }
                    }
                } else {
                    fly(mc, player, gun, from, barrelDir, ray.speed(), ray.drag(), ray.gravity(), own,
                            bright || artillery);
                }
                // The lead circle is for Anti-Air guns: they shoot ahead of what they track.
                if (bright && ray.speed() > 0 && ray.type() == dev.letitwalkautopilot.weapon.GunType.ANTI_AIR.ordinal()) {
                    muzzles = muzzles.add(from);
                    speeds += ray.speed();
                    drags += ray.drag();
                    shooters++;
                }
            }
        }

        if (!artilleryDone) {
            prediction = Prediction.MOVING;
            stillTicks = 0;
            lastBarrel = null;
        }
        Camera camera = mc.gameRenderer.getMainCamera();
        if (!camera.isInitialized()) {
            return;
        }
        Vec3 from = camera.getPosition();
        Vector3f lf = camera.getLookVector();
        Vec3 look = new Vec3(lf.x(), lf.y(), lf.z()).normalize();

        Vec3 leadPoint = null;
        if (shooters > 0) {
            leadPoint = chooseLead(mc, player, container, own, from, look, muzzles.scale(1.0 / shooters),
                    speeds / shooters, drags / shooters);
        }

        // The aim point: where the camera's ray from the centre of the screen hits a block or a creature. Into the
        // open sky, as far out as the lead circle being followed, or the sight's full reach.
        Vec3 end = from.add(look.scale(range()));
        Vec3 point = SightRay.clip(mc.level, from, end, player, own, SubLevel::logicalPose);
        Vec3 reach = point != null ? point : end;
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(player, from, reach,
                new AABB(from, reach).inflate(1.0),
                e -> !e.isSpectator() && e.isPickable() && e != player && !player.isPassengerOfSameVehicle(e)
                        && !aboard(mc, e, own),
                from.distanceToSqr(reach));
        if (entityHit != null) {
            point = entityHit.getLocation();
        }
        if (point == null && leadPoint != null) {
            point = from.add(look.scale(leadPoint.distanceTo(from)));
        }
        if (point == null) {
            // Past the loaded chunks: Distant Horizons' far terrain, when installed.
            Vec3 far = DistantHorizonsCompat.raycast("camera", from, look, range());
            point = far != null && !realChunk(mc, far) ? far : end;
        }
        // In the front view or a cinematic the camera doesn't show where the guns should go: keep the last aim.
        // (Nothing held yet: send nothing, and the guns follow the player's own look.)
        if (!AimHold.held()) {
            heldPoint = point;
            heldLook = look;
        }
        if (heldPoint != null) {
            PacketDistributor.sendToServer(new AutopilotNetwork.AimPointPayload(heldPoint, heldLook));
        }

        // Where the guns can go, when the walker's swivels keep them from the aim.
        // (Limits are in the space of what the turrets stand on: the world itself for turrets on the ground.)
        Pose3dc pose = container.getSubLevel(sight.body()) instanceof ClientSubLevel body ? body.logicalPose()
                : sight.remote() ? WORLD_POSE : null;
        if (pose != null && (sight.freedom() != SightMath.FREE || !sight.arcs().isEmpty())) {
            Vec3 dir = SightMath.constrain(look, pose.transformNormal(sight.forward()), pose.transformNormal(sight.axis()),
                    sight.freedom());
            dir = SightMath.limit(dir, sight.arcs(), pose::transformNormal).normalize();
            if (dir.dot(look) < GHOST_COS) {
                Vec3 far = from.add(dir.scale(range()));
                Vec3 hit = SightRay.clip(mc.level, from, far, player, own, SubLevel::logicalPose);
                ghost = hit == null ? far : hit;
            }
        }
    }

    /**
     * Picks the moving creature or ship nearest the sight and works out where to aim so shells from {@code muzzle} at
     * {@code speed} meet it. Returns the lead point, or null when there is no target.
     */
    @Nullable
    private static Vec3 chooseLead(Minecraft mc, LocalPlayer player, SubLevelContainer container, Set<UUID> own,
                                   Vec3 from, Vec3 look, Vec3 muzzle, double speed, double drag) {
        double best = LEAD_COS;
        Vec3 bestLead = null;
        for (Entity e : mc.level.getEntities(player, new AABB(from, from).inflate(LEAD_SEARCH))) {
            if (!(e instanceof LivingEntity living) || !living.isAlive() || e.isSpectator()
                    || player.isPassengerOfSameVehicle(e) || aboard(mc, e, own)) {
                continue;
            }
            Vec3 centre = e.getBoundingBox().getCenter();
            Vec3 lead = lead(centre, e.position().subtract(e.xo, e.yo, e.zo), muzzle, speed, drag);
            double near = lead == null ? -1 : nearness(from, look, centre, lead);
            if (near > best) {
                best = near;
                bestLead = lead;
                leadEntity = e;
                leadSub = null;
                leadOffset = lead.subtract(centre);
            }
        }
        for (SubLevel sub : container.getAllSubLevels()) {
            if (sub.isRemoved() || own.contains(sub.getUniqueId())) {
                continue;
            }
            Vec3 centre = centre(sub.boundingBox());
            if (centre.distanceToSqr(from) > range() * range()) {
                continue;
            }
            Vector3dc now = sub.logicalPose().position();
            Vector3dc before = sub.lastPose().position();
            Vec3 velocity = new Vec3(now.x() - before.x(), now.y() - before.y(), now.z() - before.z());
            Vec3 lead = lead(centre, velocity, muzzle, speed, drag);
            double near = lead == null ? -1 : nearness(from, look, centre, lead);
            if (near > best) {
                best = near;
                bestLead = lead;
                leadEntity = null;
                leadSub = sub.getUniqueId();
                leadOffset = lead.subtract(centre);
            }
        }
        return bestLead;
    }

    /** Where to aim to meet a target at {@code centre} moving {@code velocity} a tick, or null (still, or too far). */
    @Nullable
    private static Vec3 lead(Vec3 centre, Vec3 velocity, Vec3 muzzle, double speed, double drag) {
        if (velocity.lengthSqr() < MIN_TARGET_SPEED * MIN_TARGET_SPEED) {
            return null;
        }
        Vec3 lead = centre;
        for (int i = 0; i < 4; i++) {
            double ticks = Ballistics.flightTicks(lead.distanceTo(muzzle), speed, drag);
            if (Double.isNaN(ticks)) {
                return null;
            }
            lead = centre.add(velocity.scale(ticks));
        }
        return lead;
    }

    /** How close to the sight a target or its lead circle is: the larger cosine of the two. */
    private static double nearness(Vec3 from, Vec3 look, Vec3 centre, Vec3 lead) {
        return Math.max(look.dot(centre.subtract(from).normalize()), look.dot(lead.subtract(from).normalize()));
    }

    private static Vec3 centre(BoundingBox3dc bb) {
        return new Vec3((bb.minX() + bb.maxX()) / 2, (bb.minY() + bb.maxY()) / 2, (bb.minZ() + bb.maxZ()) / 2);
    }

    /**
     * Follows a shell like Minecraft moves an arrow (each tick: move, lose 1% of its speed, fall 0.05) and marks where
     * it lands. With no known speed, a straight line up to the sight's reach. Past the loaded chunks it lands on
     * Distant Horizons' far terrain, when installed; bright guns' shells are followed there first.
     */
    @Nullable
    private static Vec3 fly(Minecraft mc, LocalPlayer player, int gun, Vec3 from, Vec3 dir, float speed, float drag,
                            float gravity, Set<UUID> own, boolean bright) {
        boolean straight = speed <= 0f;
        Vec3 pos = from;
        Vec3 vel = dir.scale(straight ? 8.0 : speed);
        double travelled = 0;
        int minY = mc.level.getMinBuildHeight() - 16;
        // Shells of guns that are not selected: only worked out again every few looks, taking turns.
        if (!bright && Math.floorMod(ticks / 2 + gun, DIM_INTERVAL) != 0 && DIM.containsKey(gun)) {
            Landing last = DIM.get(gun).orElse(null);
            if (last != null) {
                landings.add(last);
            }
            return null;
        }
        if (!bright) {
            DIM.put(gun, java.util.Optional.empty());
        }
        for (int tick = 0; tick < MAX_TICKS; tick++) {
            Vec3 next = pos.add(vel);
            // Far-terrain slots: one per gun and stretch of flight (answered in the background).
            Vec3 hit = hit(mc, player, pos, next, own,
                    bright || farRays > FAR_RAYS_PER_TICK / 2 ? "gun" + gun + ":" + tick : null);
            if (hit != null) {
                land(gun, new Landing(hit, bright));
                return hit;
            }
            if (!straight && !realChunk(mc, next) && (farRays <= 0 || !DistantHorizonsCompat.present())) {
                return null;   // past everything there is to hit
            }
            travelled += vel.length();
            pos = next;
            if (straight) {
                if (travelled >= range()) {
                    land(gun, new Landing(pos, bright));
                    return null;
                }
            } else {
                vel = vel.scale(drag).add(0, -gravity, 0);
                if (pos.y < minY) {
                    return null;
                }
            }
        }
        return null;
    }

    private static void land(int gun, Landing at) {
        landings.add(at);
        if (!at.bright()) {
            DIM.put(gun, java.util.Optional.of(at));
        }
    }

    /** The last landing of each gun that is not selected (empty: it landed nowhere), by its place in the list. */
    private static final java.util.Map<Integer, java.util.Optional<Landing>> DIM = new java.util.HashMap<>();
    /** Looks between two flights of such a gun's shell (a look is every other tick). */
    private static final int DIM_INTERVAL = 4;

    /** What the last Artillery flight did, for the status line in the log when it finds no landing. */
    private static String farStatus = "";
    private static long farStatusLogged;

    /** Ticks of flight per far-terrain chord of an Artillery shell. */
    private static final int CHORD_TICKS = 8;
    /** How far a chord may start from the one last answered and still use its answer, in blocks. */
    private static final double CHORD_SLACK = 24;

    /**
     * Follows an Artillery shell to where it lands, as {@link #fly} does, but past the loaded chunks it asks Distant
     * Horizons about the flight in chords of a few ticks each (only where the shell is low enough to meet terrain), so
     * a shot several kilometres long needs few far rays, and their answers keep while the aim moves a little.
     */
    @Nullable
    private static Vec3 flyFar(Minecraft mc, LocalPlayer player, int gun, Vec3 from, Vec3 dir, float speed, float drag,
                               float gravity, Set<UUID> own) {
        Vec3 pos = from;
        Vec3 vel = dir.scale(speed);
        farEstimate = null;
        int minY = mc.level.getMinBuildHeight() - 16;
        int maxY = mc.level.getMaxBuildHeight();
        boolean far = DistantHorizonsCompat.present();
        Vec3 chord = null;
        int chordTicks = 0;
        int chords = 0;
        for (int tick = 0; tick < MAX_TICKS; tick++) {
            Vec3 next = pos.add(vel);
            Vec3 hit = SightRay.clip(mc.level, pos, next, player, own, SubLevel::logicalPose);
            if (hit != null) {
                landings.add(new Landing(hit, true));
                return hit;
            }
            boolean unloaded = !realChunk(mc, pos) || !realChunk(mc, next);
            boolean low = Math.min(pos.y, next.y) < maxY;
            if (unloaded && farEstimate == null && pos.y >= from.y && next.y < from.y) {
                farEstimate = pos.lerp(next, (pos.y - from.y) / (pos.y - next.y));
            }
            if (far && unloaded && low) {
                if (chord == null) {
                    chord = pos;
                    chordTicks = 0;
                }
                chordTicks++;
            }
            boolean last = next.y < minY || tick == MAX_TICKS - 1;
            if (chord != null && (chordTicks >= CHORD_TICKS || !(far && unloaded && low) || last)) {
                Vec3 end = far && unloaded && low ? next : pos;
                Vec3 span = end.subtract(chord);
                double length = span.length();
                if (length > 1.0e-3) {
                    Vec3 dh = DistantHorizonsCompat.raycast("art" + gun + ":" + chords, chord, span.scale(1 / length),
                            length + 1, CHORD_SLACK);
                    if (dh != null && !realChunk(mc, dh)) {
                        landings.add(new Landing(dh, true));
                        return dh;
                    }
                }
                chords++;
                chord = null;
            }
            pos = next;
            vel = vel.scale(drag).add(0, -gravity, 0);
            if (pos.y < minY) {
                farStatus = "fell out of the world after " + tick + " ticks at " + Math.round(pos.x) + ", "
                        + Math.round(pos.z) + " with " + chords + " far chords";
                return null;
            }
        }
        farStatus = "still flying after " + MAX_TICKS + " ticks at " + Math.round(pos.x) + ", " + Math.round(pos.y)
                + ", " + Math.round(pos.z) + " with " + chords + " far chords";
        return null;
    }

    /**
     * Whether the client really has this spot's chunk, with its blocks. Level.hasChunkAt is not enough: past the view
     * distance it can still answer yes (an empty stand-in chunk), and then far terrain is never asked for.
     */
    private static boolean realChunk(Minecraft mc, Vec3 spot) {
        int cx = net.minecraft.util.Mth.floor(spot.x) >> 4;
        int cz = net.minecraft.util.Mth.floor(spot.z) >> 4;
        Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
        int view = mc.options.getEffectiveRenderDistance() + 1;
        if (Math.abs(cx - (net.minecraft.util.Mth.floor(eye.x) >> 4)) > view
                || Math.abs(cz - (net.minecraft.util.Mth.floor(eye.z) >> 4)) > view) {
            return false;
        }
        net.minecraft.world.level.chunk.LevelChunk chunk = mc.level.getChunkSource().getChunk(cx, cz, false);
        return chunk != null && !(chunk instanceof net.minecraft.world.level.chunk.EmptyLevelChunk);
    }

    /** The aimer's own structures (body and turrets), which sights see through. */
    private static Set<UUID> own(AutopilotNetwork.GunSightPayload sight) {
        Set<UUID> own = new HashSet<>();
        if (sight != null) {
            own.add(sight.body());
            own.addAll(sight.own());   // legs and turrets too
            for (AutopilotNetwork.GunRay ray : sight.guns()) {
                own.add(ray.part());
            }
        }
        return own;
    }

    // ---------------------------------------------------------------- each frame: onto the screen

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        dots.clear();
        ghostOnScreen = null;
        leadOnScreen = null;
        targetOnScreen = null;
        Minecraft mc = Minecraft.getInstance();
        visible = mc.player != null && mc.level != null && sightsUp();
        if (!visible) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        Camera camera = event.getCamera();
        if (ghost != null) {
            ghostOnScreen = project(event, camera, ghost);
        }
        Vec3 centre = null;
        if (leadEntity != null && !leadEntity.isRemoved()) {
            centre = leadEntity.getPosition(partial).add(0, leadEntity.getBbHeight() / 2, 0);
        } else if (leadSub != null && SubLevelContainer.getContainer(mc.level) instanceof SubLevelContainer container
                && container.getSubLevel(leadSub) instanceof ClientSubLevel sub && !sub.isRemoved()) {
            // The box is where the ship is this tick; slide it to where it is drawn this frame.
            Vector3dc drawn = sub.renderPose(partial).position();
            Vector3dc logical = sub.logicalPose().position();
            centre = centre(sub.boundingBox()).add(drawn.x() - logical.x(), drawn.y() - logical.y(),
                    drawn.z() - logical.z());
        }
        if (centre != null) {
            targetOnScreen = project(event, camera, centre);
            leadOnScreen = project(event, camera, centre.add(leadOffset));
        }
        for (Landing landing : landings) {
            Vector2f dot = project(event, camera, landing.at());
            if (dot != null) {
                dots.add(new ScreenDot(dot, landing.bright()));
            }
        }
    }

    /**
     * A spot's place on screen, from -1 to 1 on both axes (y up), or null if behind the camera or well off screen.
     * Into the camera's own space (looking down -Z), from the camera itself: the event's model-view matrix does not
     * hold the camera's turn at this stage.
     */
    @Nullable
    private static Vector2f project(RenderLevelStageEvent event, Camera camera, Vec3 spot) {
        Vec3 rel = spot.subtract(camera.getPosition());
        Vector3f view = new Vector3f((float) rel.x, (float) rel.y, (float) rel.z);
        new Quaternionf(camera.rotation()).conjugate().transform(view);
        Vector4f clip = new Vector4f(view, 1f);
        clip.mul(event.getProjectionMatrix());
        if (clip.w <= 1.0e-4f) {
            return null;
        }
        float x = clip.x / clip.w;
        float y = clip.y / clip.w;
        return Math.abs(x) <= 1.2f && Math.abs(y) <= 1.2f ? new Vector2f(x, y) : null;
    }

    /** The sight replaces Minecraft's crosshair while it is up. */
    @SubscribeEvent
    public static void onRenderLayer(RenderGuiLayerEvent.Pre event) {
        if (visible && VanillaGuiLayers.CROSSHAIR.equals(event.getName())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!visible || mc.options.hideGui || mc.screen != null) {
            return;
        }
        GuiGraphics g = GuiTextures.onTop(event.getGuiGraphics());
        Font font = mc.font;
        int w = g.guiWidth();
        int h = g.guiHeight();
        // Colours and size from the client config.
        int dimAlpha = (AutopilotClientConfig.SPEC.isLoaded() ? AutopilotClientConfig.DIM_OPACITY.get() : 96) << 24;
        int sightRgb = AutopilotClientConfig.color(AutopilotClientConfig.SIGHT_COLOR);
        int leadRgb = AutopilotClientConfig.color(AutopilotClientConfig.LEAD_COLOR);
        int BRIGHT = 0xFF000000 | sightRgb;
        int DIM = dimAlpha | sightRgb;
        int GHOST = dimAlpha | sightRgb;
        int LEAD_BRIGHT = 0xFF000000 | leadRgb;
        float scale = AutopilotClientConfig.SPEC.isLoaded() ? AutopilotClientConfig.SIGHT_SCALE.get().floatValue() : 1f;
        // The "." glyph is one pixel at column 0, row 6: shift it so that pixel's middle sits on the spot.
        for (ScreenDot dot : dots) {
            float dx = (dot.at().x + 1f) * 0.5f * w;
            float dy = (1f - dot.at().y) * 0.5f * h;
            g.pose().pushPose();
            g.pose().translate(dx, dy, 0f);
            g.pose().scale(scale, scale, 1f);
            g.pose().translate(-0.5f, -6.5f, 0f);
            g.drawString(font, DOT, 0, 0, dot.bright() ? BRIGHT : DIM, true);
            g.pose().popPose();
        }
        if (leadOnScreen != null) {
            float lx = (leadOnScreen.x + 1f) * 0.5f * w;
            float ly = (1f - leadOnScreen.y) * 0.5f * h;
            centred(g, font, LEAD, lx, ly, LEAD_BRIGHT, scale);
            if (targetOnScreen != null) {
                float tx = (targetOnScreen.x + 1f) * 0.5f * w;
                float ty = (1f - targetOnScreen.y) * 0.5f * h;
                float span = (float) Math.hypot(tx - lx, ty - ly);
                // One dot every few pixels up to five; further out the five spread apart.
                int n = Math.max(0, Math.min(MAX_LEAD_DOTS, (int) (span / (LEAD_DOT_SPACING * scale)) - 1));
                for (int i = 1; i <= n; i++) {
                    float t = i / (float) (n + 1);
                    centred(g, font, LEAD_DOT, lx + (tx - lx) * t, ly + (ty - ly) * t, LEAD_BRIGHT, scale);
                }
            }
        }
        AutopilotNetwork.GunSightPayload sight = GunSight.current();
        String mark = sight != null && sight.weaponsControl() ? MARK_WEAPONS : MARK;
        if (ghostOnScreen != null) {
            centred(g, font, mark, (ghostOnScreen.x + 1f) * 0.5f * w, (1f - ghostOnScreen.y) * 0.5f * h, GHOST, scale);
        }
        centred(g, font, mark, w / 2f, h / 2f, BRIGHT, scale);
        WeaponSelect.loadingAround(g, mc, w / 2f, h / 2f, scale, sightRgb);
    }

    private static void centred(GuiGraphics g, Font font, String text, float x, float y, int color, float scale) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(scale, scale, 1f);
        g.pose().translate(-font.width(text) / 2f, -font.lineHeight / 2f, 0f);
        g.drawString(font, text, 0, 0, color, true);
        g.pose().popPose();
    }
}
