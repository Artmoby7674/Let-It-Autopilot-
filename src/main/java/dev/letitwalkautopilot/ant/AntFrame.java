package dev.letitwalkautopilot.ant;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * The space a Courier Ant walks in: the world itself, or one Sable sub-level (a moving structure). A sub-level's
 * blocks live in its plot, far from where they appear; its pose maps plot ("local") coordinates to the world. The
 * ant keeps its position and orientation in local coordinates, so it rides along when the structure moves.
 * A null sub-level means the world, where local and world coordinates are the same.
 */
public final class AntFrame {
    private AntFrame() {
    }

    public static SubLevel find(Level level, UUID id) {
        if (id == null) {
            return null;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        SubLevel sub = container == null ? null : container.getSubLevel(id);
        return sub == null || sub.isRemoved() ? null : sub;
    }

    public static UUID id(SubLevel sub) {
        return sub == null ? null : sub.getUniqueId();
    }

    /** The sub-level holding this block (plot coordinates), or null for the world. */
    public static SubLevel containing(Level level, BlockPos pos) {
        return Sable.HELPER.getContaining(level, pos);
    }

    public static Vec3 toWorld(Pose3dc pose, Vec3 local) {
        return pose == null ? local : pose.transformPosition(local);
    }

    public static Vec3 toLocal(Pose3dc pose, Vec3 world) {
        return pose == null ? world : pose.transformPositionInverse(world);
    }

    public static Vec3 normalToWorld(Pose3dc pose, Vec3 local) {
        return pose == null ? local : pose.transformNormal(local);
    }

    public static Vec3 normalToLocal(Pose3dc pose, Vec3 world) {
        return pose == null ? world : pose.transformNormalInverse(world);
    }

    public static Pose3dc pose(SubLevel sub) {
        return sub == null ? null : sub.logicalPose();
    }

    /** World position of a block centre, in whatever frame the block is. */
    public static Vec3 worldCenter(Level level, BlockPos pos) {
        return toWorld(pose(containing(level, pos)), Vec3.atCenterOf(pos));
    }

    /** A surface to stand on near a world point, in the world or on any sub-level there. */
    public record Spot(SubLevel sub, SurfacePath.Node node) {
    }

    /**
     * The closest standable surface to a world point, looking at the world and at every sub-level close by.
     * {@code worldUp} is the preferred surface normal, in world space. Null if nothing is within {@code reach}.
     */
    public static Spot surfaceAt(Level level, Vec3 world, Vec3 worldUp, double reach) {
        Spot best = null;
        double bestDist = reach * reach;
        SurfacePath.Node n = SurfacePath.nearest(level, world, nearest(worldUp));
        if (n != null && n.point().distanceToSqr(world) <= bestDist) {
            bestDist = n.point().distanceToSqr(world);
            best = new Spot(null, n);
        }
        for (SubLevel sub : Sable.HELPER.getAllIntersecting(level, new BoundingBox3d(new AABB(world, world)
                .inflate(reach + 1)))) {
            Pose3dc pose = pose(sub);
            Vec3 local = toLocal(pose, world);
            SurfacePath.Node m = SurfacePath.nearest(level, local, nearest(normalToLocal(pose, worldUp)));
            if (m != null && m.point().distanceToSqr(local) <= bestDist) {
                bestDist = m.point().distanceToSqr(local);
                best = new Spot(sub, m);
            }
        }
        return best;
    }

    /** The frame an entity at this world point stands in (the world unless it is on a sub-level). */
    public static UUID frameAt(Level level, Vec3 world) {
        Spot spot = surfaceAt(level, world, new Vec3(0, 1, 0), 1.5);
        return spot == null ? null : id(spot.sub());
    }

    public static Direction nearest(Vec3 v) {
        return Direction.getNearest(v.x, v.y, v.z);
    }
}
