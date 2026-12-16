package dev.letitwalkautopilot.util;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Small geometry helpers. Angles are radians; positive {@link #signedAngle} means "to the right". */
public final class Steering {
    private Steering() {
    }

    /** A Sable sub-level's transform, used to move between its local space and the world. */
    public static final class Pose {
        private final Pose3dc pose;

        private Pose(Pose3dc pose) {
            this.pose = pose;
        }

        public static Pose of(SubLevel sub) {
            return new Pose(sub.logicalPose());
        }

        public Vec3 toWorld(Vec3 local) {
            return pose.transformPosition(local);
        }

        /** Horizontal world direction a local facing points to. */
        public Vec3 forward(Direction localFacing) {
            Vec3 v = pose.transformNormal(Vec3.atLowerCornerOf(localFacing.getNormal()));
            return horizontal(v);
        }
    }

    /** World-space centre of a block, following it if it sits on a Sable sub-level. */
    public static Vec3 worldCenter(Level level, BlockPos pos) {
        Vec3 local = Vec3.atCenterOf(pos);
        SubLevel sub = Sable.HELPER.getContaining(level, pos);
        return sub == null ? local : Pose.of(sub).toWorld(local);
    }

    public static Vec3 horizontal(Vec3 v) {
        Vec3 h = new Vec3(v.x, 0, v.z);
        return h.lengthSqr() < 1.0e-9 ? new Vec3(0, 0, 1) : h.normalize();
    }

    /** Signed angle from a to b around the vertical axis. Positive = b is to the right of a (Minecraft's right hand). */
    public static double signedAngle(Vec3 a, Vec3 b) {
        Vec3 ha = horizontal(a);
        Vec3 hb = horizontal(b);
        double cross = ha.x * hb.z - ha.z * hb.x;
        double dot = ha.x * hb.x + ha.z * hb.z;
        return Math.atan2(cross, dot);
    }

    public static double wrap(double angle) {
        double a = (angle + Math.PI) % (Math.PI * 2);
        if (a < 0) {
            a += Math.PI * 2;
        }
        return a - Math.PI;
    }

    /** Largest horizontal or vertical extent of the sub-level, in blocks. */
    public static double size(SubLevel sub) {
        var bb = sub.boundingBox();
        double x = bb.maxX() - bb.minX();
        double y = bb.maxY() - bb.minY();
        double z = bb.maxZ() - bb.minZ();
        return Math.max(x, Math.max(y, z));
    }
}
