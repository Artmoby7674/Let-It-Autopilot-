package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * How Create Big Cannons shells fly, for the sights and turrets: only the AIO Shell's, whose built-in charge gives it
 * a fixed muzzle speed. Other CBC ammo depends on how much powder was stacked behind it, so it gets no prediction. A
 * cannon counts as firing AIO Shells while one is loaded in it, and, while it is empty, if its last shot was one (or
 * it has not shot yet and loads itself).
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class CannonBallistics {
    private static final String CBC = "createbigcannons";
    private static final ResourceLocation AIO = ResourceLocation.fromNamespaceAndPath(LetItWalkAutopilot.MODID, "aio_shell");
    /** A shell this close (blocks) to a cannon's muzzle when it appears came out of that cannon. */
    private static final double MUZZLE_REACH = 6;

    /** A cannon's shells: muzzle speed (blocks a tick), share of speed kept each tick, and fall each tick. */
    public record Shot(float speed, float drag, float gravity) {
    }

    /** Whether each cannon's last shot was an AIO Shell. */
    private static final Map<UUID, Boolean> LAST_AIO = new HashMap<>();

    private CannonBallistics() {
    }

    static void forgetAll() {
        LAST_AIO.clear();
    }

    /** What the cannon on this part (made of these blocks) fires, if it is AIO Shells; null otherwise. */
    @Nullable
    static Shot of(ServerLevel level, UUID part, List<BlockPos> cannon) {
        if (!net.neoforged.fml.ModList.get().isLoaded(CBC)) {
            return null;
        }
        if (cannon.isEmpty() && dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level) instanceof
                dev.ryanhcode.sable.api.sublevel.SubLevelContainer c && c.getSubLevel(part) != null) {
            var held = BigCannonGuns.mounted(level, c.getSubLevel(part));   // held by a cannon mount
            if (held != null && held.load() != dev.letitwalkautopilot.compat.cbc.BigCannons.Load.EMPTY) {
                return held.load() == dev.letitwalkautopilot.compat.cbc.BigCannons.Load.AIO ? AioShot.SHOT : null;
            }
        }
        boolean aio = switch (dev.letitwalkautopilot.compat.cbc.CannonAmmo.in(level, cannon)) {
            case AIO -> true;
            case OTHER -> false;
            // Empty: what it shot last, or an AIO Shell if it loads itself, so the sights stay up while it reloads.
            case NONE -> LAST_AIO.getOrDefault(part, BigCannonGuns.on());
        };
        return aio ? AioShot.SHOT : null;
    }

    /** Kept apart so CBC's classes are only touched when it is installed. */
    private static final class AioShot {
        static final Shot SHOT = new Shot(dev.letitwalkautopilot.compat.cbc.AioShell.SPEED,
                dev.letitwalkautopilot.compat.cbc.AioShell.DRAG, dev.letitwalkautopilot.compat.cbc.AioShell.GRAVITY);
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        Entity e = event.getEntity();
        if (!(event.getLevel() instanceof ServerLevel level) || !(e instanceof Projectile)) {
            return;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        boolean aio = AIO.equals(id);
        if (!aio && !CBC.equals(id.getNamespace())) {
            return;
        }
        UUID part = TurretAim.cannonNear(level, e.position(), MUZZLE_REACH);
        if (part != null) {
            if (LAST_AIO.size() > 4096) {
                LAST_AIO.clear();
            }
            LAST_AIO.put(part, aio);
        }
    }
}
