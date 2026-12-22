package dev.letitwalkautopilot.client;

import dev.letitwalk.client.PilotInput;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.network.GunSight;
import dev.letitwalkautopilot.util.SightRay;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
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
 * body and turrets instead of stopping against them.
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
    private static final double MIN_DISTANCE = 4;
    private static final double MAX_DISTANCE = 96;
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
        Minecraft mc = Minecraft.getInstance();
        if ((mc.options.getCameraType() != CameraType.THIRD_PERSON_BACK || !aiming()) && side != 0) {
            setSide(0, false);   // the view was changed some other way
        }
        float s = offset();
        AutopilotNetwork.GunSightPayload sight = aiming() ? GunSight.current() : null;
        Set<UUID> own = new HashSet<>();
        double distance = vanillaDistance;
        if (sight != null && SubLevelContainer.getContainer(level) instanceof SubLevelContainer container) {
            double size = 0;
            own.add(sight.body());
            for (AutopilotNetwork.GunRay ray : sight.guns()) {
                own.add(ray.part());
            }
            for (UUID id : own) {
                if (container.getSubLevel(id) instanceof ClientSubLevel sub) {
                    size = Math.max(size, size(sub));
                }
            }
            if (size > 0) {
                distance = Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, MIN_DISTANCE + size * 1.5));
            }
        }
        if (own.isEmpty() && Math.abs(s) < 1.0e-3) {
            return null;   // vanilla behind / in front
        }
        Vec3 f = new Vec3(forwards.x(), forwards.y(), forwards.z());
        Vec3 u = new Vec3(up.x(), up.y(), up.z());
        Vec3 l = new Vec3(left.x(), left.y(), left.z());
        double lift = Math.abs(s) * UP * distance;
        Vec3 target = eye.add(f.scale(-distance)).add(u.scale(lift)).add(l.scale(-s * SIDE * distance));
        Vec3 hit = SightRay.clip(level, eye, target, entity, own,
                sub -> sub instanceof ClientSubLevel c ? c.renderPose() : sub.logicalPose());
        if (hit == null) {
            return target;
        }
        Vec3 span = hit.subtract(eye);
        double length = span.length();
        return length <= MARGIN ? eye : eye.add(span.scale((length - MARGIN) / length));
    }

    /** Piloting a walker, or using a controller that has gun swivels bound to it. */
    private static boolean aiming() {
        return PilotInput.isActive() || GunSight.controlling();
    }

    private static double size(SubLevel sub) {
        var bb = sub.boundingBox();
        return Math.max(bb.maxX() - bb.minX(), Math.max(bb.maxY() - bb.minY(), bb.maxZ() - bb.minZ()));
    }
}
