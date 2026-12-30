package dev.letitwalkautopilot.weapon;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where each aiming player's camera ray hits: the centre of their screen, where the main sight sits. Sent by the
 * client every tick while piloting a walker or using a controller with gun swivels bound to it; guns aim there.
 */
public final class AimPoints {
    /** An aim point older than this (ticks) is stale: the player stopped aiming or lags; guns go back to the look. */
    private static final long FRESH = 10;
    /** Farther than this from the player, a point is ignored (more than any sight reaches). */
    private static final double MAX_DISTANCE = 8192 + 64;

    private record Point(Vec3 at, Vec3 look, long time) {
    }

    private static final Map<UUID, Point> POINTS = new ConcurrentHashMap<>();

    private AimPoints() {
    }

    static void forget(UUID player) {
        POINTS.remove(player);
    }

    static void forgetAll() {
        POINTS.clear();
    }

    public static void receive(ServerPlayer player, Vec3 point, Vec3 look) {
        if (!Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)
                || point.distanceToSqr(player.position()) > MAX_DISTANCE * MAX_DISTANCE) {
            return;
        }
        double length = look.length();
        Vec3 dir = Double.isFinite(length) && length > 1.0e-6 ? look.scale(1 / length) : null;
        POINTS.put(player.getUUID(), new Point(point, dir, player.serverLevel().getGameTime()));
    }

    /** Which way the player's camera looks, in the world, if a fresh aim point brought it. */
    @Nullable
    static Vec3 look(ServerPlayer player) {
        Point p = fresh(player);
        return p == null ? null : p.look();
    }

    /** The player's aim point, if a fresh one arrived. */
    @Nullable
    static Vec3 of(ServerPlayer player) {
        Point p = fresh(player);
        return p == null ? null : p.at();
    }

    @Nullable
    private static Point fresh(ServerPlayer player) {
        Point p = POINTS.get(player.getUUID());
        if (p == null) {
            return null;
        }
        long age = player.serverLevel().getGameTime() - p.time();
        if (age < 0 || age > FRESH) {
            POINTS.remove(player.getUUID());
            return null;
        }
        return p;
    }
}
