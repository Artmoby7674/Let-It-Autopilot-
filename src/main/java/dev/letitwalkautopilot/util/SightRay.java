package dev.letitwalkautopilot.util;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * A block ray cast for sights. Two things differ from a plain clip: a hit on a Sable structure comes back in that
 * structure's own plot space, so it is brought back to the world; and the walker's own structures (its body and
 * turrets, {@code ignore}) do not stop the ray, so a sight from the pilot's seat sees past the walker it sits in.
 */
public final class SightRay {
    private static final int MAX_SKIPS = 16;

    private SightRay() {
    }

    /** Where the ray from {@code from} to {@code to} first hits a block, in the world, or null if it hits nothing. */
    @Nullable
    public static Vec3 clip(Level level, Vec3 from, Vec3 to, @Nullable Entity entity, Set<UUID> ignore,
                            Function<SubLevel, Pose3dc> pose) {
        Hit hit = hit(level, from, to, entity, ignore, pose);
        return hit == null ? null : hit.world();
    }

    /**
     * A block hit: where in the world, and the structure it belongs to (null for the world's own blocks) with the
     * spot in that structure's own space.
     */
    public record Hit(Vec3 world, @Nullable SubLevel sub, Vec3 local) {
    }

    /** Like {@link #clip}, also telling which structure was hit. */
    @Nullable
    public static Hit hit(Level level, Vec3 from, Vec3 to, @Nullable Entity entity, Set<UUID> ignore,
                          Function<SubLevel, Pose3dc> pose) {
        Vec3 span = to.subtract(from);
        double length = span.length();
        if (length < 1.0e-6) {
            return null;
        }
        Vec3 dir = span.scale(1.0 / length);
        Vec3 start = from;
        for (int i = 0; i < MAX_SKIPS; i++) {
            BlockHitResult hit = level.clip(new ClipContext(start, to, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, entity == null ? net.minecraft.world.phys.shapes.CollisionContext.empty() : net.minecraft.world.phys.shapes.CollisionContext.of(entity)));
            if (hit.getType() == HitResult.Type.MISS) {
                return null;
            }
            Vec3 at = hit.getLocation();
            SubLevel sub = Sable.HELPER.getContaining(level, at);
            Vec3 world = sub == null ? at : pose.apply(sub).transformPosition(at);
            if (sub == null || !ignore.contains(sub.getUniqueId())) {
                return new Hit(world, sub, at);
            }
            // Our own walker: carry on just past the block it hit.
            double along = world.subtract(from).dot(dir);
            if (along >= length) {
                return null;
            }
            start = from.add(dir.scale(Math.max(along, start.subtract(from).dot(dir)) + 0.3));
        }
        return null;
    }
}
