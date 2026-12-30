package dev.letitwalkautopilot.client;

import dev.letitwalk.client.PilotInput;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.network.GunSight;
import dev.letitwalkautopilot.util.SightRay;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Two more F5 views, over the shoulder: top left and top right, only while piloting a walker (Pilot Controls, a
 * remote or a panel) or using a controller that has gun swivels bound to it. F5 then goes first person, behind, top left, top right, in front; on foot it is vanilla's. The camera glides between behind, top left and top right in half a second, easing out.
 * While piloting a walker, every third-person view backs off with the walker's size and looks past the walker's own
 * body and turrets instead of stopping against them. Sitting on any structure, every third-person view looks past it
 * and everything joined to it. The camera never goes lower than 2 blocks above the solid ground under it.
 */
public final class ShoulderCam {
    /** -1 top left, 0 straight behind, 1 top right. */
    private static int side;
    private static float from;
    private static long movedAt;
    private static final long GLIDE_MS = 500;

    /** Sideways and upward offsets of the shoulder views, as shares of the camera distance. */
    private static final double SIDE = 0.3;
    private static final double UP = 0.18;
    /** How far back the camera goes, as a share of the distance the vehicle's size asks for. */
    private static final double BACK = 0.5;
    private static final double MIN_DISTANCE = 4;
    private static final double MAX_DISTANCE = 256;
    private static final double MARGIN = 0.3;

    private ShoulderCam() {
    }

    /** F5 pressed on {@code current}: where to go next. */
    public static CameraType cycle(CameraType current, CameraType vanillaNext) {
        if (current != CameraType.THIRD_PERSON_BACK || !aiming()) {
            setSide(0, false);
            return vanillaNext;
        }
        if (side == 0) {
            setSide(-1, true);
            return current;
        }
        if (side == -1) {
            setSide(1, true);
            return current;
        }
        setSide(0, false);
        return vanillaNext;
    }

    private static void setSide(int next, boolean glide) {
        from = glide ? offset() : next;
        movedAt = System.currentTimeMillis();
        side = next;
    }

    /** Which shoulder view is on: -1 top left, 0 none (behind, first person or in front), 1 top right. */
    public static int side() {
        Minecraft mc = Minecraft.getInstance();
        return mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK && aiming() ? side : 0;
    }

    /** The current sideways position, gliding: -1 left, 0 behind, 1 right. */
    private static float offset() {
        float t = Math.min(1f, (System.currentTimeMillis() - movedAt) / (float) GLIDE_MS);
        float eased = 1f - (1f - t) * (1f - t) * (1f - t);   // ease out
        return from + (side - from) * eased;
    }

    /**
     * Where the third-person camera goes, starting from the eye ({@code eye}, in the world) and the camera's own axes.
     * Null to leave it to vanilla (plain behind or in front, not piloting).
     */
    @Nullable
    public static Vec3 place(Level level, @Nullable Entity entity, Vec3 eye, Vector3f forwards, Vector3f up,
                             Vector3f left, float vanillaDistance) {
        if (AimHold.cinematic()) {
            return null;   // Ji AFK Cinematic is filming: its camera, not ours
        }
        Minecraft mc = Minecraft.getInstance();
        if ((mc.options.getCameraType() != CameraType.THIRD_PERSON_BACK || !aiming()) && side != 0) {
            setSide(0, false);   // the view was changed some other way
        }
        float s = offset();
        AutopilotNetwork.GunSightPayload sight = aiming() ? GunSight.current() : null;
        Set<UUID> own = new HashSet<>();
        double distance = vanillaDistance;
        boolean sized = false;
        if (sight != null) {
            own.add(sight.body());
            for (AutopilotNetwork.GunRay ray : sight.guns()) {
                own.add(ray.part());
            }
        }
        own.addAll(seatedOn(level, entity));
        if (sight != null && SubLevelContainer.getContainer(level) instanceof SubLevelContainer container) {
            // Back off with the whole vehicle: every part together (body, legs, turrets, what it sits on).
            AABB all = null;
            for (UUID id : own) {
                if (container.getSubLevel(id) instanceof ClientSubLevel sub && !sub.isRemoved()) {
                    all = all == null ? box(sub) : all.minmax(box(sub));
                }
            }
            if (all != null) {
                double size = Math.max(all.getXsize(), Math.max(all.getYsize(), all.getZsize()));
                distance = Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, MIN_DISTANCE + size * 1.5));
                sized = true;
            }
        }
        if (own.isEmpty() && Math.abs(s) < 1.0e-3) {
            return null;   // vanilla behind / in front
        }
        Vec3 f = new Vec3(forwards.x(), forwards.y(), forwards.z());
        Vec3 u = new Vec3(up.x(), up.y(), up.z());
        Vec3 l = new Vec3(left.x(), left.y(), left.z());
        double lift = Math.abs(s) * UP * distance;
        // The size only half counts backwards; sideways and up it counts in full, to see past the vehicle's side.
        double back = sized ? Math.max(MIN_DISTANCE, distance * BACK) : distance;
        Vec3 target = eye.add(f.scale(-back)).add(u.scale(lift)).add(l.scale(-s * SIDE * distance));
        Vec3 hit = SightRay.clip(level, eye, target, entity, own,
                sub -> sub instanceof ClientSubLevel c ? c.renderPose() : sub.logicalPose());
        Vec3 placed;
        if (hit == null) {
            placed = target;
        } else {
            Vec3 span = hit.subtract(eye);
            double length = span.length();
            placed = length <= MARGIN ? eye : eye.add(span.scale((length - MARGIN) / length));
        }
        return clearOfGround(level, eye, aboveGround(level, entity, placed));
    }

    /** How far (blocks) the camera keeps from the world's blocks on every side, so they never cut into the view. */
    private static final double CLEARANCE = 0.25;

    /**
     * {@code at} moved back toward the eye until no world block is within {@link #CLEARANCE} of it (a ray that grazes
     * a slope leaves the camera almost touching it). Structures don't count: the camera looks past one's own.
     */
    private static Vec3 clearOfGround(Level level, Vec3 eye, Vec3 at) {
        Vec3 back = eye.subtract(at);
        double length = back.length();
        if (length < 1.0e-6) {
            return at;
        }
        Vec3 step = back.scale(Math.min(CLEARANCE, length) / length);
        Vec3 p = at;
        for (double moved = 0; moved < length; moved += CLEARANCE) {
            if (!touchesBlocks(level, p)) {
                return p;
            }
            p = p.add(step);
        }
        return eye;
    }

    private static boolean touchesBlocks(Level level, Vec3 p) {
        AABB box = new AABB(p, p).inflate(CLEARANCE);
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int x = net.minecraft.util.Mth.floor(box.minX); x <= net.minecraft.util.Mth.floor(box.maxX); x++) {
            for (int y = net.minecraft.util.Mth.floor(box.minY); y <= net.minecraft.util.Mth.floor(box.maxY); y++) {
                for (int z = net.minecraft.util.Mth.floor(box.minZ); z <= net.minecraft.util.Mth.floor(box.maxZ); z++) {
                    pos.set(x, y, z);
                    var shape = level.getBlockState(pos).getCollisionShape(level, pos);
                    if (!shape.isEmpty() && shape.bounds().move(pos).intersects(box)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** How high above the ground's solid blocks the camera stays (grass and flowers don't count). */
    private static final double GROUND_CLEARANCE = 2;

    /**
     * {@code at} lifted, if needed, onto an invisible floor {@link #GROUND_CLEARANCE} blocks above the solid ground
     * under it, so looking up never puts the camera in the grass. Only the world's own blocks count, not structures;
     * a ceiling above stops the lift.
     */
    private static Vec3 aboveGround(Level level, @Nullable Entity entity, Vec3 at) {
        int x = net.minecraft.util.Mth.floor(at.x);
        int z = net.minecraft.util.Mth.floor(at.z);
        int y = net.minecraft.util.Mth.floor(at.y);
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        double top = Double.NEGATIVE_INFINITY;
        for (int dy = 0; dy <= GROUND_CLEARANCE + 1; dy++) {
            pos.set(x, y - dy, z);
            var shape = level.getBlockState(pos).getCollisionShape(level, pos);
            if (!shape.isEmpty()) {
                top = pos.getY() + shape.max(net.minecraft.core.Direction.Axis.Y);
                break;
            }
        }
        double floor = top + GROUND_CLEARANCE;
        if (at.y >= floor) {
            return at;
        }
        Vec3 lifted = new Vec3(at.x, floor, at.z);
        // Don't lift through a ceiling (a cave, an overhang): stop just under it.
        net.minecraft.world.phys.BlockHitResult roof = level.clip(new net.minecraft.world.level.ClipContext(at, lifted,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                entity == null ? net.minecraft.world.phys.shapes.CollisionContext.empty()
                        : net.minecraft.world.phys.shapes.CollisionContext.of(entity)));
        if (roof.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
            return new Vec3(at.x, Math.max(at.y, roof.getLocation().y - MARGIN), at.z);
        }
        return lifted;
    }

    /** How long (ms) the structures the player sits on are kept before they are looked for again. */
    private static final long SEATED_MS = 250;
    /** Structures this close (blocks) to each other count as joined. */
    private static final double TOUCH = 0.5;
    private static long seatedAt;
    @Nullable
    private static UUID seatedRoot;
    private static Set<UUID> seated = Set.of();

    /**
     * The structure {@code entity} sits on and every structure joined to it (legs, turrets, parts on hinges and
     * bearings): what touches it, what touches those, and so on. Sable does not tell the client how structures are
     * joined, so touching is taken to mean joined. Empty when not sitting on a structure.
     */
    private static Set<UUID> seatedOn(Level level, @Nullable Entity entity) {
        SubLevel seat = entity == null ? null : Sable.HELPER.getVehicleSubLevel(entity);
        if (seat == null || !(SubLevelContainer.getContainer(level) instanceof SubLevelContainer container)) {
            seatedRoot = null;
            seated = Set.of();
            return seated;
        }
        long now = System.currentTimeMillis();
        if (seat.getUniqueId().equals(seatedRoot) && now - seatedAt < SEATED_MS) {
            return seated;
        }
        java.util.List<SubLevel> all = new java.util.ArrayList<>();
        for (SubLevel sub : container.getAllSubLevels()) {
            if (!sub.isRemoved()) {
                all.add(sub);
            }
        }
        Set<UUID> found = new HashSet<>();
        java.util.List<SubLevel> queue = new java.util.ArrayList<>();
        found.add(seat.getUniqueId());
        queue.add(seat);
        for (int i = 0; i < queue.size() && queue.size() < 256; i++) {
            AABB box = box(queue.get(i)).inflate(TOUCH);
            for (SubLevel other : all) {
                if (!found.contains(other.getUniqueId()) && box.intersects(box(other))) {
                    found.add(other.getUniqueId());
                    queue.add(other);
                }
            }
        }
        seatedRoot = seat.getUniqueId();
        seatedAt = now;
        seated = found;
        return seated;
    }

    private static AABB box(SubLevel sub) {
        var bb = sub.boundingBox();   // world space
        return new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ());
    }

    /** Piloting a walker, or using a controller that has gun swivels bound to it. */
    private static boolean aiming() {
        return PilotInput.isActive() || GunSight.controlling();
    }

}
