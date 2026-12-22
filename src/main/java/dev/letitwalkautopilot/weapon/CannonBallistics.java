package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * How Create Big Cannons shells fly, learned from real shots: a cannon's muzzle speed depends on its powder and
 * barrel, and its shells' drag and gravity on the shell and on CBC's settings, none of which can be read off the
 * blocks simply. So each shell leaving a known cannon (one the sights have found on a walker or turret) is watched
 * for its first ticks: its speed, how much of it it keeps a tick (drag) and how fast it falls (gravity). The sights
 * then show that cannon's landing dot and lead circle, and turrets allow for the drop, from the next shot on.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class CannonBallistics {
    private static final String CBC = "createbigcannons";
    /** A shell this close (blocks) to a cannon's muzzle when it appears came out of that cannon. */
    private static final double MUZZLE_REACH = 6;

    /** A cannon's shells: muzzle speed (blocks a tick), share of speed kept each tick, and fall each tick. */
    public record Shot(float speed, float drag, float gravity) {
    }

    /** A shell being watched: its cannon's part, and its speed last tick (null before the first). */
    private static final class Watch {
        final Entity shell;
        final UUID part;
        final float speed;
        @Nullable
        Vec3 last;
        int ticks;

        Watch(Entity shell, UUID part, float speed) {
            this.shell = shell;
            this.part = part;
            this.speed = speed;
        }
    }

    private static final Map<UUID, Shot> SHOTS = new HashMap<>();
    private static final List<Watch> WATCHING = new ArrayList<>();

    private CannonBallistics() {
    }

    /** What the cannon on this part fires, once a shot from it was seen; null before. */
    @Nullable
    static Shot of(UUID part) {
        return SHOTS.get(part);
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        Entity e = event.getEntity();
        if (!(event.getLevel() instanceof ServerLevel level) || !(e instanceof Projectile)
                || !CBC.equals(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getNamespace())
                || WATCHING.size() > 64) {
            return;
        }
        UUID part = TurretAim.cannonNear(level, e.position(), MUZZLE_REACH);
        if (part != null) {
            WATCHING.add(new Watch(e, part, (float) e.getDeltaMovement().length()));
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (WATCHING.isEmpty()) {
            return;
        }
        for (java.util.Iterator<Watch> it = WATCHING.iterator(); it.hasNext(); ) {
            Watch w = it.next();
            if (w.shell.isRemoved() || ++w.ticks > 6) {
                it.remove();
                continue;
            }
            Vec3 now = w.shell.getDeltaMovement();
            if (w.last != null && w.last.lengthSqr() > 1.0e-4) {
                // One tick of flight: now = last * drag + (0, -gravity, 0).
                double flatLast = Math.hypot(w.last.x, w.last.z);
                double drag = flatLast > 1.0e-3 ? Math.hypot(now.x, now.z) / flatLast : now.length() / w.last.length();
                drag = Math.max(0.8, Math.min(1.0, drag));
                double gravity = Math.max(0, Math.min(0.5, w.last.y * drag - now.y));
                float speed = w.speed > 0.05f ? w.speed : (float) w.last.length();
                SHOTS.put(w.part, new Shot(speed, (float) drag, (float) gravity));
                it.remove();
                continue;
            }
            w.last = now;
        }
    }
}
